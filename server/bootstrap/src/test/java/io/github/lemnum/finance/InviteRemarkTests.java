package io.github.lemnum.finance;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lemnum.finance.application.domain.JsonUtil;
import io.github.lemnum.finance.application.domain.Security;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 邀请预填成员备注（V2.3）端到端验收：邀请 remark 落库与展示、受邀人不可见、
 * 备注不入审计事件、接受邀请后直接写入 ledger_member.remark、超长 1004、空白等同未填。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class InviteRemarkTests {

    @Value("${local.server.port}")
    private int port;
    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    private record Resp(int status, int code, String message, Object data) {}

    private Resp call(String method, String path, Object body, String token, int expectStatus) {
        try {
            String json = body == null ? null : JsonUtil.stringify(body);
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(java.time.Duration.ofSeconds(20))
                    .header("Content-Type", "application/json");
            if (token != null) b.header("Authorization", "Bearer " + token);
            if (json != null) b.method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            else b.method(method, HttpRequest.BodyPublishers.noBody());
            HttpResponse<String> resp = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            assertThat(resp.statusCode()).as(method + " " + path + " -> " + resp.body()).isEqualTo(expectStatus);
            Map<String, Object> root = JsonUtil.parseMap(resp.body());
            assertThat(root).isNotNull();
            return new Resp(resp.statusCode(), ((Number) root.get("code")).intValue(),
                    String.valueOf(root.get("message")), root.get("data"));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private Map<String, Object> okMap(String method, String path, Object body, String token) {
        Resp r = call(method, path, body, token, 200);
        assertThat(r.code).as(method + " " + path + " message=" + r.message).isZero();
        assertThat(r.data).isInstanceOf(Map.class);
        return map(r.data);
    }

    private List<Map<String, Object>> okList(String method, String path, Object body, String token) {
        Resp r = call(method, path, body, token, 200);
        assertThat(r.code).as(method + " " + path + " message=" + r.message).isZero();
        assertThat(r.data).isInstanceOf(List.class);
        return mapList(r.data);
    }

    private Resp fail(String method, String path, Object body, String token, int expectStatus, int expectCode) {
        Resp r = call(method, path, body, token, expectStatus);
        assertThat(r.code).as(method + " " + path + " message=" + r.message).isEqualTo(expectCode);
        return r;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> mapList(Object o) {
        return (List<Map<String, Object>>) o;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Map<String, Object> body(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private String registerViaInvite(String admin, String silentCode) {
        Map<String, Object> silent = okMap("POST", "/api/auth/login/silent", body("code", silentCode), null);
        assertThat(silent.get("needInvite")).isEqualTo(true);
        String ticket = str(silent.get("ticket"));
        Map<String, Object> inv = okMap("POST", "/api/admin/registration-invites",
                body("channel", "code", "targetValue", null, "ttlHours", 24, "maxUses", 1), admin);
        Map<String, Object> redeemed = okMap("POST", "/api/auth/invite/redeem",
                body("code", str(inv.get("code")), "ticket", ticket), null);
        return str(redeemed.get("token"));
    }

    @Test
    void 邀请预填备注接受后落为成员备注() {
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO sys_user(id, username, nickname, status, register_source, registered_at, activated_at) "
                + "VALUES ('u_inv_owner','invowner','邀请验收','active','admin',?,?)", now, now);
        jdbc.update("INSERT INTO sys_user_identity(id, user_id, provider, identifier, credential, allow_login, verified, verified_at, created_at) "
                + "VALUES ('id_inv_owner_pw','u_inv_owner','password','u_inv_owner',?,1,1,?,?)",
                Security.hashPassword("InvOwner12345"), now, now);
        jdbc.update("INSERT INTO sys_user_role(id, user_id, role_id, granted_by_user_id, granted_at) VALUES (?,?,?,?,?)",
                "ur_inv_owner", "u_inv_owner", "role_admin", null, now);
        String admin = str(okMap("POST", "/api/auth/login/password",
                body("username", "invowner", "password", "InvOwner12345"), null).get("token"));

        String ledgerId = str(okMap("POST", "/api/ledgers", body("name", "邀请备注之家"), admin).get("id"));

        // ---------- 受邀人 1：注册后按用户名邀请 ----------
        String t1 = registerViaInvite(admin, "dev:inv-remark-1");
        String name1 = str(okMap("GET", "/api/me", null, t1).get("username"));

        // 超长备注（21 字）→ 1004，且不落邀请
        fail("POST", "/api/ledgers/" + ledgerId + "/invites",
                body("inviteeType", "username", "inviteeValue", name1, "presetRoleCode", "maintainer", "ttlHours", 24,
                        "remark", "一二三四五六七八九十一二三四五六七八九十一"), admin, 400, 1004);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_invite WHERE ledger_id=?", Long.class, ledgerId)).isZero();

        // 正常带备注（前后空白 trim）→ 响应 / 列表 / 落库都带 remark
        Map<String, Object> inv1 = okMap("POST", "/api/ledgers/" + ledgerId + "/invites",
                body("inviteeType", "username", "inviteeValue", name1, "presetRoleCode", "maintainer", "ttlHours", 24,
                        "remark", "  二叔  "), admin);
        String inv1Id = str(inv1.get("id"));
        assertThat(str(inv1.get("remark"))).isEqualTo("二叔");
        assertThat(jdbc.queryForObject("SELECT remark FROM ledger_invite WHERE id=?", String.class, inv1Id)).isEqualTo("二叔");
        List<Map<String, Object>> ownerInvites = okList("GET", "/api/ledgers/" + ledgerId + "/invites", null, admin);
        assertThat(ownerInvites).anyMatch(i -> inv1Id.equals(i.get("id")) && "二叔".equals(i.get("remark")));
        // 备注是 owner 私称：不写进全员可见的审计事件
        String inviteEventAfter = jdbc.queryForObject(
                "SELECT after_json FROM ledger_event WHERE ledger_id=? AND action='member.invite' AND target_id=?",
                String.class, ledgerId, inv1Id);
        assertThat(inviteEventAfter).doesNotContain("二叔");

        // 受邀人视角：我的账本邀请不含 remark
        List<Map<String, Object>> myInvites = okList("GET", "/api/me/ledger-invites", null, t1);
        Map<String, Object> mine = myInvites.stream().filter(i -> inv1Id.equals(i.get("id"))).findFirst().orElseThrow();
        assertThat(mine).doesNotContainKey("remark");

        // 接受邀请：受邀人看到的 MemberView 不带 remark；落库的 ledger_member.remark 已是「二叔」
        Map<String, Object> accepted = okMap("POST", "/api/me/ledger-invites/" + inv1Id + "/accept", null, t1);
        assertThat(map(accepted.get("member")).get("remark")).isNull();
        List<Map<String, Object>> members = okList("GET", "/api/ledgers/" + ledgerId + "/members", null, admin);
        Map<String, Object> m1 = members.stream().filter(m -> name1.equals(m.get("username"))).findFirst().orElseThrow();
        assertThat(str(m1.get("remark"))).isEqualTo("二叔");
        assertThat(m1.get("canRemark")).isEqualTo(true);
        assertThat(jdbc.queryForObject("SELECT remark FROM ledger_member WHERE id=?", String.class, str(m1.get("id")))).isEqualTo("二叔");
        // 受邀人自己（非 owner）查成员列表仍看不到备注
        List<Map<String, Object>> t1View = okList("GET", "/api/ledgers/" + ledgerId + "/members", null, t1);
        assertThat(t1View).allSatisfy(m -> assertThat(m.get("remark")).isNull());

        // ---------- 受邀人 2：备注为纯空白等同未填 ----------
        String t2 = registerViaInvite(admin, "dev:inv-remark-2");
        String name2 = str(okMap("GET", "/api/me", null, t2).get("username"));
        Map<String, Object> inv2 = okMap("POST", "/api/ledgers/" + ledgerId + "/invites",
                body("inviteeType", "username", "inviteeValue", name2, "presetRoleCode", "auditor", "ttlHours", 24,
                        "remark", "   "), admin);
        assertThat(inv2.get("remark")).isNull();
        assertThat(jdbc.queryForObject("SELECT remark FROM ledger_invite WHERE id=?", String.class, str(inv2.get("id")))).isNull();
        okMap("POST", "/api/me/ledger-invites/" + inv2.get("id") + "/accept", null, t2);
        List<Map<String, Object>> members2 = okList("GET", "/api/ledgers/" + ledgerId + "/members", null, admin);
        Map<String, Object> m2 = members2.stream().filter(m -> name2.equals(m.get("username"))).findFirst().orElseThrow();
        assertThat(m2.get("remark")).isNull();

        // ---------- 不带 remark 字段的邀请照常创建 ----------
        String t3 = registerViaInvite(admin, "dev:inv-remark-3");
        String name3 = str(okMap("GET", "/api/me", null, t3).get("username"));
        Map<String, Object> inv3 = okMap("POST", "/api/ledgers/" + ledgerId + "/invites",
                body("inviteeType", "username", "inviteeValue", name3, "presetRoleCode", "auditor", "ttlHours", 24), admin);
        assertThat(inv3.get("remark")).isNull();
        // 恰好 20 字通过；撤销邀请的响应同样带回 remark
        String name4 = str(okMap("GET", "/api/me", null, registerViaInvite(admin, "dev:inv-remark-4")).get("username"));
        Map<String, Object> inv4 = okMap("POST", "/api/ledgers/" + ledgerId + "/invites",
                body("inviteeType", "username", "inviteeValue", name4, "presetRoleCode", "maintainer", "ttlHours", 24,
                        "remark", "一二三四五六七八九十一二三四五六七八九十"), admin);
        assertThat(str(inv4.get("remark"))).hasSize(20);
        Map<String, Object> revoked = okMap("POST", "/api/ledgers/" + ledgerId + "/invites/" + inv4.get("id") + "/revoke", null, admin);
        assertThat(str(revoked.get("remark"))).hasSize(20);
    }
}
