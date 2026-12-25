package io.github.lemnum.finance.adaptor.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Security;
import io.github.lemnum.finance.application.port.SqlGateway;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AuthFilterTest {

    /** 只返回预置用户行的 SqlGateway 桩。 */
    private static final class StubGateway implements SqlGateway {
        Map<String, Object> user;
        String lastSql;

        @Override
        public List<Map<String, Object>> query(String sql, Object... args) {
            return new ArrayList<>();
        }

        @Override
        public Map<String, Object> queryOne(String sql, Object... args) {
            lastSql = sql;
            return user;
        }

        @Override
        public int update(String sql, Object... args) {
            return 0;
        }

        @Override
        public long count(String sql, Object... args) {
            return 0;
        }
    }

    private static Map<String, Object> user(String status, int tokenVersion) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", "u1");
        m.put("status", status);
        m.put("token_version", tokenVersion);
        return m;
    }

    private record Result(int status, String body, boolean chained, String uid, String sql) {}

    private static Result filter(StubGateway gateway, String method, String uri, String authHeader) throws Exception {
        AuthFilter filter = new AuthFilter(gateway);
        MockHttpServletRequest req = new MockHttpServletRequest(method, uri);
        if (authHeader != null) req.addHeader("Authorization", authHeader);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean(false);
        filter.doFilter(req, resp, (request, response) -> chained.set(true));
        return new Result(resp.getStatus(), resp.getContentAsString(), chained.get(),
                (String) req.getAttribute("uid"), gateway.lastSql);
    }

    @Test
    void publicPathsBypassAuthentication() throws Exception {
        StubGateway s = new StubGateway();
        for (String[] p : new String[][]{
                {"GET", "/api/health"},
                {"GET", "/api/auth/captcha"},
                {"POST", "/api/auth/sms/send"},
                {"POST", "/api/auth/login/silent"},
                {"POST", "/api/auth/login/sms"},
                {"POST", "/api/auth/login/password"},
                {"POST", "/api/auth/invite/redeem"},
                {"GET", "/web/index.html"}}) {
            Result r = filter(s, p[0], p[1], null);
            assertThat(r.chained()).as(p[0] + " " + p[1]).isTrue();
            assertThat(r.status()).isEqualTo(200);
            assertThat(r.sql()).isNull();
        }
        // 同路径不同方法不豁免
        Result wrongMethod = filter(new StubGateway(), "POST", "/api/auth/captcha", null);
        assertThat(wrongMethod.chained()).isFalse();
        assertThat(wrongMethod.status()).isEqualTo(401);
    }

    @Test
    void missingOrMalformedAuthorizationReturns2001() throws Exception {
        Result missing = filter(new StubGateway(), "GET", "/api/me", null);
        assertThat(missing.status()).isEqualTo(401);
        assertThat(missing.chained()).isFalse();
        assertThat(missing.body()).contains("\"code\":2001").contains("\"data\":null");

        Result basic = filter(new StubGateway(), "GET", "/api/me", "Basic abc");
        assertThat(basic.status()).isEqualTo(401);
        assertThat(basic.body()).contains("\"code\":2001");

        Result garbage = filter(new StubGateway(), "GET", "/api/me", "Bearer not-a-token");
        assertThat(garbage.status()).isEqualTo(401);
        assertThat(garbage.body()).contains("\"code\":2001");
    }

    @Test
    void validTokenRequiresActiveUserAndMatchingTokenVersion() throws Exception {
        StubGateway s = new StubGateway();
        s.user = user("active", 2);
        String token = Security.signToken("u1", 2, 60_000L);

        Result ok = filter(s, "GET", "/api/me", "Bearer " + token);
        assertThat(ok.chained()).isTrue();
        assertThat(ok.uid()).isEqualTo("u1");
        assertThat(ok.sql()).contains("sys_user");

        Result unknownUser = filter(new StubGateway(), "GET", "/api/me", "Bearer " + token);
        assertThat(unknownUser.status()).isEqualTo(401);
        assertThat(unknownUser.body()).contains("\"code\":2001");

        StubGateway disabled = new StubGateway();
        disabled.user = user("disabled", 2);
        Result disabledResult = filter(disabled, "GET", "/api/me", "Bearer " + token);
        assertThat(disabledResult.status()).isEqualTo(401);
        assertThat(disabledResult.body()).contains("\"code\":2003");

        StubGateway stale = new StubGateway();
        stale.user = user("active", 3);
        Result staleResult = filter(stale, "GET", "/api/me", "Bearer " + token);
        assertThat(staleResult.status()).isEqualTo(401);
        assertThat(staleResult.body()).contains("\"code\":2003");
    }

    @Test
    void writeErrorEscapesMessageAndSetsJsonContentType() throws Exception {
        MockHttpServletResponse resp = new MockHttpServletResponse();
        AuthFilter.writeError(resp, ApiException.of(1004, "含\"引号\"的消息"));
        assertThat(resp.getStatus()).isEqualTo(400);
        assertThat(resp.getContentType()).isEqualTo("application/json;charset=UTF-8");
        assertThat(resp.getContentAsString())
                .isEqualTo("{\"code\":1004,\"message\":\"含\\\"引号\\\"的消息\",\"data\":null}");
    }
}
