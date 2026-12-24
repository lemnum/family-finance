package io.github.lemnum.finance.adaptor.config;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.common.domain.CanonicalJson;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.domain.Security;
import io.github.lemnum.finance.application.port.SqlGateway;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** L1 登录态拦截：校验 HMAC token、账号 active、token_version 一致。 */
@Component
public class AuthFilter extends OncePerRequestFilter {
    private final SqlGateway db;

    public AuthFilter(SqlGateway db) {
        this.db = db;
    }

    private static boolean isPublic(HttpServletRequest req) {
        String path = req.getRequestURI();
        String method = req.getMethod();
        if (!path.startsWith("/api/")) return true;
        if ("/api/health".equals(path)) return true;
        if ("GET".equals(method) && "/api/auth/captcha".equals(path)) return true;
        if ("POST".equals(method) && "/api/auth/sms/send".equals(path)) return true;
        if ("POST".equals(method) && path.startsWith("/api/auth/login/")) return true;
        return "POST".equals(method) && "/api/auth/invite/redeem".equals(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse resp, FilterChain chain)
            throws ServletException, IOException {
        if (isPublic(req)) {
            chain.doFilter(req, resp);
            return;
        }
        try {
            String auth = req.getHeader("Authorization");
            if (auth == null || !auth.startsWith("Bearer ")) {
                throw ApiException.of(2001, "未登录或登录凭证无效");
            }
            Security.TokenPayload payload = Security.verifyToken(auth.substring(7).trim());
            Map<String, Object> user = db.queryOne("SELECT * FROM sys_user WHERE id=? AND deleted_seq=0", payload.userId());
            if (user == null) throw ApiException.of(2001, "未登录或登录凭证无效");
            if (!"active".equals(Rows.str(user, "status"))) {
                throw ApiException.of(2003, "登录态已失效，请重新登录");
            }
            if (Rows.integer(user, "token_version", 0) != payload.tokenVersion()) {
                throw ApiException.of(2003, "登录态已失效，请重新登录");
            }
            req.setAttribute("uid", payload.userId());
            chain.doFilter(req, resp);
        } catch (ApiException e) {
            writeError(resp, e);
        } catch (Exception e) {
            writeError(resp, ApiException.of(9001, "服务内部错误"));
        }
    }

    public static void writeError(HttpServletResponse resp, ApiException e) throws IOException {
        resp.setStatus(e.httpStatus());
        resp.setContentType("application/json;charset=UTF-8");
        String json = "{\"code\":" + e.code() + ",\"message\":" + CanonicalJson.quote(e.getMessage()) + ",\"data\":null}";
        resp.getOutputStream().write(json.getBytes(StandardCharsets.UTF_8));
    }
}
