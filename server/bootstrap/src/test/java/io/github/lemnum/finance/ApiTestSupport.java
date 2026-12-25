package io.github.lemnum.finance;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lemnum.finance.application.domain.JsonUtil;
import io.github.lemnum.finance.application.domain.Security;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/** 接口集成测试公共支撑：HTTP 调用、响应壳断言、管理员与普通用户造数。 */
abstract class ApiTestSupport {

    @Value("${local.server.port}")
    protected int port;
    @Autowired
    protected JdbcTemplate jdbc;

    protected final HttpClient http = HttpClient.newHttpClient();

    protected record Resp(int status, int code, String message, Object data) {}

    protected record AdminSession(String token, String userId) {}

    protected record Registered(String userId, String username, String token) {}

    protected HttpResponse<String> send(String method, String path, Object body, String token) {
        try {
            String json = body == null ? null : JsonUtil.stringify(body);
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(java.time.Duration.ofSeconds(20))
                    .header("Content-Type", "application/json");
            if (token != null) b.header("Authorization", "Bearer " + token);
            if (json != null) b.method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            else b.method(method, HttpRequest.BodyPublishers.noBody());
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    protected Resp call(String method, String path, Object body, String token, int expectStatus) {
        HttpResponse<String> resp = send(method, path, body, token);
        assertThat(resp.statusCode()).as(method + " " + path + " -> " + resp.body()).isEqualTo(expectStatus);
        Map<String, Object> root = JsonUtil.parseMap(resp.body());
        assertThat(root).as(method + " " + path + " -> " + resp.body()).isNotNull();
        return new Resp(resp.statusCode(), ((Number) root.get("code")).intValue(),
                String.valueOf(root.get("message")), root.get("data"));
    }

    protected Map<String, Object> okMap(String method, String path, Object body, String token) {
        Resp r = call(method, path, body, token, 200);
        assertThat(r.code).as(method + " " + path + " message=" + r.message).isZero();
        assertThat(r.data).as(method + " " + path).isInstanceOf(Map.class);
        return map(r.data);
    }

    protected List<Map<String, Object>> okList(String method, String path, Object body, String token) {
        Resp r = call(method, path, body, token, 200);
        assertThat(r.code).as(method + " " + path + " message=" + r.message).isZero();
        assertThat(r.data).as(method + " " + path).isInstanceOf(List.class);
        return mapList(r.data);
    }

    protected void okEmpty(String method, String path, Object body, String token) {
        Resp r = call(method, path, body, token, 200);
        assertThat(r.code).as(method + " " + path + " message=" + r.message).isZero();
        assertThat(r.data).as(method + " " + path).isNull();
    }

    protected Resp fail(String method, String path, Object body, String token, int expectStatus, int expectCode) {
        Resp r = call(method, path, body, token, expectStatus);
        assertThat(r.code).as(method + " " + path + " message=" + r.message).isEqualTo(expectCode);
        return r;
    }

    @SuppressWarnings("unchecked")
    protected static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    protected static List<Map<String, Object>> mapList(Object o) {
        return (List<Map<String, Object>>) o;
    }

    @SuppressWarnings("unchecked")
    protected static List<Object> values(Object o) {
        return (List<Object>) o;
    }

    protected static long num(Object o) {
        return ((Number) o).longValue();
    }

    protected static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    protected static Map<String, Object> body(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    protected static Map<String, Object> findByName(List<Map<String, Object>> list, String name) {
        return list.stream().filter(m -> name.equals(m.get("name"))).findFirst()
                .orElseThrow(() -> new AssertionError("未找到 " + name + " in " + list));
    }

    @SuppressWarnings("unchecked")
    protected static Map<String, Object> findNode(List<Map<String, Object>> tree, String name) {
        for (Map<String, Object> n : tree) {
            if (name.equals(n.get("name"))) return n;
            Object ch = n.get("children");
            if (ch instanceof List<?> l && !l.isEmpty()) {
                Map<String, Object> hit = findNode((List<Map<String, Object>>) l, name);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    /** 直接落库建平台管理员并走密码登录，返回 token 与 userId。 */
    protected AdminSession createAdmin(String username) {
        long now = System.currentTimeMillis();
        String uid = "u_" + username;
        jdbc.update("INSERT INTO sys_user(id, username, nickname, status, register_source, registered_at, activated_at) "
                + "VALUES (?,?,?, 'active','admin',?,?)", uid, username, "管理员", now, now);
        jdbc.update("INSERT INTO sys_user_identity(id, user_id, provider, identifier, credential, allow_login, verified, verified_at, created_at) "
                        + "VALUES (?,?, 'password', ?, ?, 1, 1, ?, ?)",
                "id_" + username + "_pw", uid, uid, Security.hashPassword("Admin12345"), now, now);
        jdbc.update("INSERT INTO sys_user_role(id, user_id, role_id, granted_by_user_id, granted_at) VALUES (?,?,?,?,?)",
                "ur_" + username, uid, "role_admin", null, now);
        Map<String, Object> login = okMap("POST", "/api/auth/login/password",
                body("username", username, "password", "Admin12345"), null);
        return new AdminSession(str(login.get("token")), str(map(login.get("me")).get("id")));
    }

    /** 通过管理端注册邀请 + 静默登录票据 + 邀请码兑换，创建一个普通用户。 */
    protected Registered registerUser(String adminToken, String openidSuffix) {
        // 其他测试类可能改动系统配置（共享库），这里显式固定前提：关闭自助注册、开放 code 渠道
        jdbc.update("UPDATE system_config SET config_value='false' WHERE config_key='registration_open'");
        jdbc.update("UPDATE system_config SET config_value='code,phone' WHERE config_key='registration_invite_channels'");
        Map<String, Object> inv = okMap("POST", "/api/admin/registration-invites",
                body("channel", "code", "targetValue", null, "ttlHours", 24, "maxUses", 1), adminToken);
        Map<String, Object> silent = okMap("POST", "/api/auth/login/silent",
                body("code", "dev:" + openidSuffix), null);
        assertThat(silent.get("needInvite")).isEqualTo(true);
        Map<String, Object> redeemed = okMap("POST", "/api/auth/invite/redeem",
                body("code", str(inv.get("code")), "ticket", str(silent.get("ticket"))), null);
        Map<String, Object> me = map(redeemed.get("me"));
        return new Registered(str(me.get("id")), str(me.get("username")), str(redeemed.get("token")));
    }

    protected String createLedger(String token, String name, String templateKey) {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("name", name);
        if (templateKey != null) req.put("templateKey", templateKey);
        return str(okMap("POST", "/api/ledgers", req, token).get("id"));
    }

    /** 走 HTTP 取验证码并从 SVG 中解析出图形码文本。 */
    protected Map<String, Object> captchaPair() {
        Map<String, Object> c = okMap("GET", "/api/auth/captcha", null, null);
        String image = str(c.get("image"));
        assertThat(image).startsWith("data:image/svg+xml;base64,");
        String svg = new String(Base64.getDecoder().decode(image.substring("data:image/svg+xml;base64,".length())),
                StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("<text[^>]*>([^<]+)</text>").matcher(svg);
        assertThat(m.find()).isTrue();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("captchaId", c.get("captchaId"));
        out.put("captchaCode", m.group(1));
        return out;
    }

    protected static List<Object> list(Object... items) {
        return new ArrayList<>(List.of(items));
    }
}
