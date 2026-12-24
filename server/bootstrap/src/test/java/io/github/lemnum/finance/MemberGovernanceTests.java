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
 * 成员治理（V2.2）端到端验收：成员备注、退出账本、转让创建者、canRemove/canRemark 派生、错误码与时序。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class MemberGovernanceTests {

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

    private void okEmpty(String method, String path, Object body, String token) {
        Resp r = call(method, path, body, token, 200);
        assertThat(r.code).as(method + " " + path + " message=" + r.message).isZero();
        assertThat(r.data).isNull();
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

    private static Map<String, Object> byUsername(List<Map<String, Object>> members, String username) {
        return members.stream().filter(m -> username.equals(m.get("username"))).findFirst()
                .orElseThrow(() -> new AssertionError("未找到成员 " + username + " in " + members));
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

    private long eventCount(String ledgerId, String action) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM ledger_event WHERE ledger_id=? AND action=?",
                Long.class, ledgerId, action);
        return n == null ? 0 : n;
    }

    @Test
    void 成员备注退出与转让创建者() {
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO sys_user(id, username, nickname, status, register_source, registered_at, activated_at) "
                + "VALUES ('u_gov_admin','govadmin','治理管理员','active','admin',?,?)", now, now);
        jdbc.update("INSERT INTO sys_user_identity(id, user_id, provider, identifier, credential, allow_login, verified, verified_at, created_at) "
                + "VALUES ('id_gov_admin_pw','u_gov_admin','password','u_gov_admin',?,1,1,?,?)",
                Security.hashPassword("GovAdmin12345"), now, now);
        jdbc.update("INSERT INTO sys_user_role(id, user_id, role_id, granted_by_user_id, granted_at) VALUES (?,?,?,?,?)",
                "ur_gov_admin", "u_gov_admin", "role_admin", null, now);
        String admin = str(okMap("POST", "/api/auth/login/password",
                body("username", "govadmin", "password", "GovAdmin12345"), null).get("token"));

        String ledgerId = str(okMap("POST", "/api/ledgers", body("name", "治理验收之家"), admin).get("id"));
        String ownerMemberId = str(okMap("GET", "/api/ledgers/" + ledgerId, null, admin).get("ownerMemberId"));

        // ---------- 准备三个成员：U1 维护者、U2 审计者、U3 维护者 ----------
        String u1 = registerViaInvite(admin, "dev:gov-user-1");
        String u2 = registerViaInvite(admin, "dev:gov-user-2");
        String u3 = registerViaInvite(admin, "dev:gov-user-3");
        String name1 = str(okMap("GET", "/api/me", null, u1).get("username"));
        String name2 = str(okMap("GET", "/api/me", null, u2).get("username"));
        String name3 = str(okMap("GET", "/api/me", null, u3).get("username"));
        for (String name : List.of(name1, name2, name3)) {
            String role = name2.equals(name) ? "auditor" : "maintainer";
            Map<String, Object> inv = okMap("POST", "/api/ledgers/" + ledgerId + "/invites",
                    body("inviteeType", "username", "inviteeValue", name, "presetRoleCode", role, "ttlHours", 24), admin);
            String token = name.equals(name1) ? u1 : (name.equals(name2) ? u2 : u3);
            okMap("POST", "/api/me/ledger-invites/" + inv.get("id") + "/accept", null, token);
        }

        List<Map<String, Object>> members = okList("GET", "/api/ledgers/" + ledgerId + "/members", null, admin);
        Map<String, Object> m1 = byUsername(members, name1);
        Map<String, Object> m2 = byUsername(members, name2);
        Map<String, Object> m3 = byUsername(members, name3);
        String member1 = str(m1.get("id"));
        String member2 = str(m2.get("id"));
        String member3 = str(m3.get("id"));

        // canRemove / canRemark：owner 对其他 active 成员为 true；owner 自己 false
        assertThat(m1.get("canRemove")).isEqualTo(true);
        assertThat(m1.get("canRemark")).isEqualTo(true);
        Map<String, Object> ownerRow = members.stream().filter(m -> memberIdMatches(m, ownerMemberId)).findFirst().orElseThrow();
        assertThat(ownerRow.get("canRemove")).isEqualTo(false);
        assertThat(ownerRow.get("canRemark")).isEqualTo(false);
        // 非 owner 视角：自己看自己 / 看别人都没有管理标记，remark 不可见
        List<Map<String, Object>> u1View = okList("GET", "/api/ledgers/" + ledgerId + "/members", null, u1);
        assertThat(u1View).allSatisfy(m -> {
            assertThat(m.get("canRemove")).isEqualTo(false);
            assertThat(m.get("canRemark")).isEqualTo(false);
            assertThat(m.get("remark")).isNull();
        });

        // ---------- 成员备注：写 / 清除 / 超长 / 越权 / 给创建者 / 不存在 ----------
        long eventsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM ledger_event WHERE ledger_id=?", Long.class, ledgerId);
        Map<String, Object> remarked = okMap("PUT", "/api/ledgers/" + ledgerId + "/members/" + member1 + "/remark",
                body("remark", "  孩子爸  "), admin);
        assertThat(str(remarked.get("remark"))).isEqualTo("孩子爸");
        assertThat(str(jdbc.queryForObject("SELECT remark FROM ledger_member WHERE id=?", String.class, member1))).isEqualTo("孩子爸");
        // 备注不写审计事件（全员可见事件里不泄露私称）
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_event WHERE ledger_id=?", Long.class, ledgerId)).isEqualTo(eventsBefore);
        // 非 owner 看不到备注
        List<Map<String, Object>> u1View2 = okList("GET", "/api/ledgers/" + ledgerId + "/members", null, u1);
        assertThat(byUsername(u1View2, name1).get("remark")).isNull();
        // 空白 = 清除
        assertThat(okMap("PUT", "/api/ledgers/" + ledgerId + "/members/" + member1 + "/remark",
                body("remark", "   "), admin).get("remark")).isNull();
        assertThat(jdbc.queryForObject("SELECT remark FROM ledger_member WHERE id=?", String.class, member1)).isNull();
        // 超长 20 字 → 1004；恰好 20 字通过
        fail("PUT", "/api/ledgers/" + ledgerId + "/members/" + member1 + "/remark",
                body("remark", "一二三四五六七八九十一二三四五六七八九十一"), admin, 400, 1004);
        assertThat(okMap("PUT", "/api/ledgers/" + ledgerId + "/members/" + member1 + "/remark",
                body("remark", "一二三四五六七八九十一二三四五六七八九十"), admin).get("remark")).isNotNull();
        // 非 owner → 3007
        fail("PUT", "/api/ledgers/" + ledgerId + "/members/" + member1 + "/remark",
                body("remark", "越权"), u1, 403, 3007);
        // 给创建者本人写备注 → 1015
        fail("PUT", "/api/ledgers/" + ledgerId + "/members/" + ownerMemberId + "/remark",
                body("remark", "自己"), admin, 400, 1015);
        // 成员不存在 → 4008
        fail("PUT", "/api/ledgers/" + ledgerId + "/members/NOPE/remark",
                body("remark", "x"), admin, 404, 4008);

        // ---------- 转让创建者校验：转给自己 / 转给审计者 → 1015；非 owner → 3007 ----------
        fail("POST", "/api/ledgers/" + ledgerId + "/transfer-owner",
                body("targetMemberId", ownerMemberId), admin, 400, 1015);
        fail("POST", "/api/ledgers/" + ledgerId + "/transfer-owner",
                body("targetMemberId", member2), admin, 400, 1015);
        fail("POST", "/api/ledgers/" + ledgerId + "/transfer-owner",
                body("targetMemberId", member1), u1, 403, 3007);
        fail("POST", "/api/ledgers/" + ledgerId + "/transfer-owner",
                body("targetMemberId", "NOPE"), admin, 404, 4008);
        fail("POST", "/api/ledgers/" + ledgerId + "/transfer-owner",
                body(), admin, 400, 1001);

        // ---------- 转让给维护者 U1 ----------
        Map<String, Object> afterTransfer = okMap("POST", "/api/ledgers/" + ledgerId + "/transfer-owner",
                body("targetMemberId", member1), admin);
        assertThat(afterTransfer.get("isOwner")).isEqualTo(false);
        assertThat(str(afterTransfer.get("myRoleCode"))).isEqualTo("maintainer");
        assertThat(eventCount(ledgerId, "member.transfer_owner")).isEqualTo(1);
        // 新 owner 视图；旧 owner 变为普通维护者
        Map<String, Object> u1Ledger = okMap("GET", "/api/ledgers/" + ledgerId, null, u1);
        assertThat(u1Ledger.get("isOwner")).isEqualTo(true);
        assertThat(str(u1Ledger.get("ownerMemberId"))).isEqualTo(member1);
        // 旧 owner 管理操作 → 3007；且成员列表里 canRemove 全部为 false
        fail("PATCH", "/api/ledgers/" + ledgerId + "/members/" + member1,
                body("roleCode", "auditor"), admin, 403, 3007);
        List<Map<String, Object>> oldOwnerView = okList("GET", "/api/ledgers/" + ledgerId + "/members", null, admin);
        assertThat(oldOwnerView).allSatisfy(m -> {
            assertThat(m.get("canRemove")).isEqualTo(false);
            assertThat(m.get("canRemark")).isEqualTo(false);
        });
        // 新 owner 可以管理：给旧 owner 写备注、改审计者角色
        assertThat(okMap("PUT", "/api/ledgers/" + ledgerId + "/members/" + ownerMemberId + "/remark",
                body("remark", "老账本主人"), u1).get("remark")).isEqualTo("老账本主人");
        Map<String, Object> promoted = okMap("PATCH", "/api/ledgers/" + ledgerId + "/members/" + member2,
                body("roleCode", "maintainer"), u1);
        assertThat(str(promoted.get("roleCode"))).isEqualTo("maintainer");

        // ---------- 创建者不能退出（3015） ----------
        fail("POST", "/api/ledgers/" + ledgerId + "/leave", null, u1, 403, 3015);

        // ---------- 普通成员退出（active 账本） ----------
        okEmpty("POST", "/api/ledgers/" + ledgerId + "/leave", null, u3);
        assertThat(eventCount(ledgerId, "member.leave")).isEqualTo(1);
        fail("GET", "/api/ledgers/" + ledgerId, null, u3, 404, 4001);
        fail("POST", "/api/ledgers/" + ledgerId + "/leave", null, u3, 404, 4001);
        List<Map<String, Object>> afterLeave = okList("GET", "/api/ledgers/" + ledgerId + "/members", null, u1);
        assertThat(afterLeave).noneMatch(m -> name3.equals(m.get("username")));
        // 被移除/退出的成员不再出现在 active 列表，owner 历史落库行仍在
        assertThat(jdbc.queryForObject("SELECT status FROM ledger_member WHERE id=?", String.class, member3)).isEqualTo("removed");

        // ---------- 归档后：写操作 3008，但退出仍允许 ----------
        Map<String, Object> archived = okMap("POST", "/api/ledgers/" + ledgerId + "/archive", null, u1);
        assertThat(str(archived.get("status"))).isEqualTo("archived");
        fail("PUT", "/api/ledgers/" + ledgerId + "/members/" + ownerMemberId + "/remark",
                body("remark", "归档改备注"), u1, 403, 3008);
        fail("POST", "/api/ledgers/" + ledgerId + "/transfer-owner",
                body("targetMemberId", ownerMemberId), u1, 403, 3008);
        fail("DELETE", "/api/ledgers/" + ledgerId + "/members/" + member2, null, u1, 403, 3008);
        // 归档账本仍可退出
        okEmpty("POST", "/api/ledgers/" + ledgerId + "/leave", null, u2);
        okEmpty("POST", "/api/ledgers/" + ledgerId + "/leave", null, admin);
        List<Map<String, Object>> remaining = okList("GET", "/api/ledgers/" + ledgerId + "/members", null, u1);
        assertThat(remaining).hasSize(1);
        assertThat(str(remaining.get(0).get("id"))).isEqualTo(member1);
        // 已退出成员看账本 → 4001；我的账本列表里也没有它
        fail("GET", "/api/ledgers/" + ledgerId, null, admin, 404, 4001);
        List<Map<String, Object>> adminLedgers = okList("GET", "/api/ledgers", null, admin);
        assertThat(adminLedgers).noneMatch(l -> ledgerId.equals(l.get("id")));
        // 唯一 owner 仍是 U1；归档账本 owner 仍不能退出
        fail("POST", "/api/ledgers/" + ledgerId + "/leave", null, u1, 403, 3015);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger WHERE owner_member_id=?", Long.class, ownerMemberId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger WHERE owner_member_id=?", Long.class, member1)).isEqualTo(1);
    }

    private static boolean memberIdMatches(Map<String, Object> m, String id) {
        return id.equals(str(m.get("id")));
    }
}
