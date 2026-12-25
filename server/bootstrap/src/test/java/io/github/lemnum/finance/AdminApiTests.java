package io.github.lemnum.finance;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** 管理端接口验收：用户/角色/能力、系统配置、注册邀请、系统日志、角色模板与越权拒绝（admin.md）。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AdminApiTests extends ApiTestSupport {

    @Test
    void adminUsersStatusRolesAndCapabilities() {
        AdminSession admin = createAdmin("sysadmin1");
        String token = admin.token();
        Registered target = registerUser(token, "admin-api-target");
        String tId = target.userId();
        String tName = target.username();

        // ---- 列表（keyword / status / roleCode）与详情 ----
        Map<String, Object> page = okMap("GET", "/api/admin/users?keyword=" + tName + "&status=active", null, token);
        assertThat(mapList(page.get("items"))).hasSize(1);
        assertThat(str(mapList(page.get("items")).get(0).get("id"))).isEqualTo(tId);
        assertThat(num(page.get("total"))).isEqualTo(1);
        assertThat(num(page.get("page"))).isEqualTo(1);
        assertThat(page.get("hasMore")).isEqualTo(false);
        fail("GET", "/api/admin/users?status=weird", null, token, 400, 1018);
        fail("GET", "/api/admin/users?page=0", null, token, 400, 1018);
        fail("GET", "/api/admin/users?size=101", null, token, 400, 1018);

        Map<String, Object> detail = okMap("GET", "/api/admin/users/" + tId, null, token);
        assertThat(str(detail.get("username"))).isEqualTo(tName);
        assertThat(detail.get("isSelf")).isEqualTo(false);
        assertThat(detail.get("isAdmin")).isEqualTo(false);
        assertThat(values(detail.get("roles"))).contains("ROLE_NORMAL");
        assertThat(mapList(detail.get("identities"))).anyMatch(i -> "miniapp".equals(i.get("provider")));
        assertThat(mapList(detail.get("capabilities"))).isEmpty();
        assertThat(okMap("GET", "/api/admin/users/" + admin.userId(), null, token).get("isSelf")).isEqualTo(true);
        fail("GET", "/api/admin/users/NOPE", null, token, 404, 4009);

        // ---- 能力覆盖 ----
        Map<String, Object> capped = okMap("PUT", "/api/admin/users/" + tId + "/capabilities",
                body("items", List.of(body("capCode", "max_ledgers", "capValue", -1))), token);
        assertThat(mapList(capped.get("capabilities")))
                .anyMatch(c -> "max_ledgers".equals(c.get("capCode")) && num(c.get("capValue")) == -1);
        fail("PUT", "/api/admin/users/" + tId + "/capabilities",
                body("items", List.of(body("capCode", "no_such_cap", "capValue", 1))), token, 400, 1005);
        fail("PUT", "/api/admin/users/" + tId + "/capabilities",
                body("items", List.of(body("capCode", "max_ledgers"))), token, 400, 1001);
        fail("PUT", "/api/admin/users/" + tId + "/capabilities", body(), token, 400, 1001);
        fail("PUT", "/api/admin/users/NOPE/capabilities",
                body("items", List.of(body("capCode", "max_ledgers", "capValue", 1))), token, 404, 4009);
        // 覆盖同一项不新增行；空 items 合法
        Map<String, Object> capped2 = okMap("PUT", "/api/admin/users/" + tId + "/capabilities",
                body("items", List.of(body("capCode", "max_ledgers", "capValue", 3))), token);
        assertThat(mapList(capped2.get("capabilities"))).hasSize(1);
        assertThat(num(mapList(capped2.get("capabilities")).get(0).get("capValue"))).isEqualTo(3);
        Map<String, Object> emptyCap = okMap("PUT", "/api/admin/users/" + tId + "/capabilities",
                body("items", List.of()), token);
        assertThat(mapList(emptyCap.get("capabilities"))).hasSize(1);

        // ---- 角色全量替换 ----
        fail("PUT", "/api/admin/users/" + tId + "/roles", body("roleCodes", List.of()), token, 400, 1001);
        fail("PUT", "/api/admin/users/" + tId + "/roles",
                body("roleCodes", List.of("ROLE_NOT_EXIST")), token, 400, 1015);
        fail("PUT", "/api/admin/users/" + admin.userId() + "/roles",
                body("roleCodes", List.of("ROLE_NORMAL")), token, 403, 3011);
        fail("PUT", "/api/admin/users/NOPE/roles", body("roleCodes", List.of("ROLE_NORMAL")), token, 404, 4009);

        Map<String, Object> withAdmin = okMap("PUT", "/api/admin/users/" + tId + "/roles",
                body("roleCodes", List.of("ROLE_ADMIN", "ROLE_NORMAL")), token);
        assertThat(values(withAdmin.get("roles"))).containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_NORMAL");
        assertThat(withAdmin.get("isAdmin")).isEqualTo(true);
        // 重复提交相同集合幂等
        Map<String, Object> idem = okMap("PUT", "/api/admin/users/" + tId + "/roles",
                body("roleCodes", List.of("ROLE_NORMAL", "ROLE_ADMIN")), token);
        assertThat(values(idem.get("roles"))).containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_NORMAL");
        Map<String, Object> demoted = okMap("PUT", "/api/admin/users/" + tId + "/roles",
                body("roleCodes", List.of("ROLE_NORMAL")), token);
        assertThat(values(demoted.get("roles"))).containsExactly("ROLE_NORMAL");
        assertThat(demoted.get("isAdmin")).isEqualTo(false);

        // ---- 启停账号 ----
        fail("PATCH", "/api/admin/users/" + tId + "/status", body("status", "deleted"), token, 400, 1001);
        fail("PATCH", "/api/admin/users/" + admin.userId() + "/status", body("status", "disabled"), token, 403, 3010);
        Map<String, Object> disabled = okMap("PATCH", "/api/admin/users/" + tId + "/status",
                body("status", "disabled"), token);
        assertThat(str(disabled.get("status"))).isEqualTo("disabled");
        // 禁用使 token_version+1，旧 token 立即失效
        Resp stale = call("GET", "/api/me", null, target.token(), 401);
        assertThat(stale.code()).isIn(2001, 2003);
        // 重复禁用幂等
        assertThat(str(okMap("PATCH", "/api/admin/users/" + tId + "/status",
                body("status", "disabled"), token).get("status"))).isEqualTo("disabled");
        Map<String, Object> enabled = okMap("PATCH", "/api/admin/users/" + tId + "/status",
                body("status", "active"), token);
        assertThat(str(enabled.get("status"))).isEqualTo("active");

        // 账号 disabled 后不能访问普通接口（重新造一个被禁用用户验证登录拦截）
        Registered blocked = registerUser(token, "admin-api-blocked");
        okMap("PATCH", "/api/admin/users/" + blocked.userId() + "/status", body("status", "disabled"), token);
        Resp blockedCall = call("GET", "/api/me", null, blocked.token(), 401);
        assertThat(blockedCall.code()).isIn(2001, 2003);

        // ---- 系统日志按目标过滤，能查到刚才的动作 ----
        Map<String, Object> logs = okMap("GET",
                "/api/admin/admin-logs?targetType=user&targetId=" + tId + "&size=100", null, token);
        List<Map<String, Object>> logItems = mapList(logs.get("items"));
        assertThat(logItems).extracting(l -> str(l.get("action")))
                .contains("user.capability.update", "user.role.update", "user.status.update");
        assertThat(logItems).allMatch(l -> tId.equals(str(l.get("targetId"))));
        Map<String, Object> ignored = okMap("GET", "/api/admin/admin-logs?targetType=user&targetId=" + tId
                + "&from=0&to=1", null, token);
        assertThat(mapList(ignored.get("items"))).isEmpty();
        fail("GET", "/api/admin/admin-logs?from=abc", null, token, 400, 1018);
    }

    @Test
    void adminConfigInvitesAndRoleTemplates() {
        AdminSession admin = createAdmin("sysadmin2");
        String token = admin.token();

        // ---- 配置读取与校验 ----
        List<Map<String, Object>> configs = okList("GET", "/api/admin/config", null, token);
        assertThat(configs).extracting(c -> str(c.get("key")))
                .contains("registration_open", "registration_invite_channels", "sms_interval_seconds",
                        "sms_daily_per_phone", "sms_hourly_per_ip", "sms_daily_total_alert");
        Map<String, Object> openRow = configs.stream().filter(c -> "registration_open".equals(c.get("key")))
                .findFirst().orElseThrow();
        assertThat(values(openRow.get("editableBy"))).contains("config.registration.write");

        fail("PUT", "/api/admin/config/not_a_key", body("value", "1"), token, 400, 1031);
        fail("PUT", "/api/admin/config/registration_open", body("value", "yes"), token, 400, 1031);
        fail("PUT", "/api/admin/config/registration_open", body(), token, 400, 1001);
        fail("PUT", "/api/admin/config/registration_invite_channels", body("value", "code,wechat"), token, 400, 1031);
        fail("PUT", "/api/admin/config/registration_invite_channels", body("value", "code,code"), token, 400, 1031);
        fail("PUT", "/api/admin/config/registration_invite_channels", body("value", "code,,phone"), token, 400, 1031);
        fail("PUT", "/api/admin/config/registration_invite_ttl_hours", body("value", "0"), token, 400, 1031);
        fail("PUT", "/api/admin/config/registration_invite_ttl_hours", body("value", "721"), token, 400, 1031);
        fail("PUT", "/api/admin/config/sms_daily_per_phone", body("value", "abc"), token, 400, 1031);
        fail("PUT", "/api/admin/config/sms_daily_per_phone", body("value", "101"), token, 400, 1031);

        // 合法修改并回读（改回原值，避免影响其他测试）
        Map<String, Object> updated = okMap("PUT", "/api/admin/config/sms_hourly_per_ip",
                body("value", "100"), token);
        assertThat(str(updated.get("value"))).isEqualTo("100");
        assertThat(str(updated.get("updatedByUserId"))).isEqualTo(admin.userId());
        okMap("PUT", "/api/admin/config/sms_hourly_per_ip", body("value", "1000"), token);

        // ---- 注册邀请 ----
        fail("POST", "/api/admin/registration-invites", body("channel", "wechat"), token, 400, 1030);
        fail("POST", "/api/admin/registration-invites", body("channel", "code", "targetValue", "x"), token, 400, 1030);
        fail("POST", "/api/admin/registration-invites", body("channel", "phone", "targetValue", "123"), token, 400, 1017);
        fail("POST", "/api/admin/registration-invites", body("channel", "code", "ttlHours", 721), token, 400, 1001);
        fail("POST", "/api/admin/registration-invites", body("channel", "code", "maxUses", 51), token, 400, 1001);

        Map<String, Object> invite = okMap("POST", "/api/admin/registration-invites",
                body("channel", "code", "targetValue", null, "ttlHours", 24, "maxUses", 1), token);
        String inviteId = str(invite.get("id"));
        assertThat(str(invite.get("code"))).hasSize(8);
        assertThat(str(invite.get("status"))).isEqualTo("pending");
        assertThat(invite.get("usable")).isEqualTo(true);
        assertThat(invite.get("expired")).isEqualTo(false);

        assertThat(mapList(okMap("GET", "/api/admin/registration-invites?status=pending&size=100", null, token)
                .get("items"))).extracting(i -> str(i.get("id"))).contains(inviteId);
        assertThat(mapList(okMap("GET", "/api/admin/registration-invites?channel=code&size=100", null, token)
                .get("items"))).extracting(i -> str(i.get("id"))).contains(inviteId);

        Map<String, Object> revoked = okMap("POST", "/api/admin/registration-invites/" + inviteId + "/revoke",
                null, token);
        assertThat(str(revoked.get("status"))).isEqualTo("revoked");
        fail("POST", "/api/admin/registration-invites/" + inviteId + "/revoke", null, token, 409, 5010);
        fail("POST", "/api/admin/registration-invites/NOPE/revoke", null, token, 404, 4010);
        assertThat(mapList(okMap("GET", "/api/admin/registration-invites?status=pending&size=100", null, token)
                .get("items"))).extracting(i -> str(i.get("id"))).doesNotContain(inviteId);

        // ---- 账本角色模板 ----
        Map<String, Object> templates = okMap("GET", "/api/admin/ledger-role-templates", null, token);
        List<Map<String, Object>> roles = mapList(templates.get("roles"));
        assertThat(roles).extracting(r -> str(r.get("roleCode"))).containsExactly("maintainer", "auditor");
        Map<String, Object> maintainerBefore = roles.get(0);
        assertThat(mapList(maintainerBefore.get("permissions"))).hasSize(8);
        assertThat(mapList(maintainerBefore.get("permissions"))).anyMatch(p ->
                "category.write".equals(p.get("permCode")) && Boolean.FALSE.equals(p.get("allow")));

        // 模板层改 category.write 0 → 1 → 0（恢复默认，避免污染其他测试建账）
        Map<String, Object> granted = okMap("PUT",
                "/api/admin/ledger-role-templates/maintainer/permissions/category.write", body("allow", 1), token);
        assertThat(mapList(granted.get("permissions"))).anyMatch(p ->
                "category.write".equals(p.get("permCode")) && Boolean.TRUE.equals(p.get("allow")));
        Map<String, Object> restored = okMap("PUT",
                "/api/admin/ledger-role-templates/maintainer/permissions/category.write", body("allow", 0), token);
        assertThat(mapList(restored.get("permissions"))).anyMatch(p ->
                "category.write".equals(p.get("permCode")) && Boolean.FALSE.equals(p.get("allow")));

        fail("PUT", "/api/admin/ledger-role-templates/ghost/permissions/category.write",
                body("allow", 1), token, 400, 1015);
        fail("PUT", "/api/admin/ledger-role-templates/maintainer/permissions/member.invite",
                body("allow", 1), token, 400, 1016);
        fail("PUT", "/api/admin/ledger-role-templates/auditor/permissions/record.write",
                body("allow", 1), token, 400, 1016);
        fail("PUT", "/api/admin/ledger-role-templates/maintainer/permissions/category.write",
                body("allow", 2), token, 400, 1001);
        fail("PUT", "/api/admin/ledger-role-templates/maintainer/permissions/category.write",
                body(), token, 400, 1001);

        // ---- 日志覆盖配置 / 邀请 / 角色模板动作 ----
        Map<String, Object> sysLogs = okMap("GET", "/api/admin/admin-logs?size=100", null, token);
        assertThat(mapList(sysLogs.get("items"))).extracting(l -> str(l.get("action")))
                .contains("config.write", "invite.create", "invite.revoke", "ledger_role_template.write");
    }

    @Test
    void nonAdminCannotAccessAdminApis() {
        AdminSession admin = createAdmin("sysadmin3");
        Registered normal = registerUser(admin.token(), "admin-api-outsider-user");

        fail("GET", "/api/admin/overview", null, normal.token(), 403, 3001);
        fail("GET", "/api/admin/users", null, normal.token(), 403, 3001);
        fail("GET", "/api/admin/users/" + normal.userId(), null, normal.token(), 403, 3001);
        fail("PUT", "/api/admin/users/" + normal.userId() + "/roles",
                body("roleCodes", List.of("ROLE_ADMIN")), normal.token(), 403, 3001);
        fail("PUT", "/api/admin/users/" + normal.userId() + "/capabilities",
                body("items", List.of(body("capCode", "max_ledgers", "capValue", -1))), normal.token(), 403, 3001);
        fail("GET", "/api/admin/config", null, normal.token(), 403, 3001);
        fail("PUT", "/api/admin/config/sms_interval_seconds", body("value", "60"), normal.token(), 403, 3001);
        fail("GET", "/api/admin/registration-invites", null, normal.token(), 403, 3001);
        fail("POST", "/api/admin/registration-invites", body("channel", "code"), normal.token(), 403, 3001);
        fail("GET", "/api/admin/admin-logs", null, normal.token(), 403, 3001);
        fail("GET", "/api/admin/ledger-role-templates", null, normal.token(), 403, 3001);
        fail("PUT", "/api/admin/ledger-role-templates/maintainer/permissions/category.write",
                body("allow", 1), normal.token(), 403, 3001);

        // 未登录访问管理端 → 401/2001
        fail("GET", "/api/admin/overview", null, null, 401, 2001);
        fail("PUT", "/api/admin/config/sms_interval_seconds", body("value", "60"), null, 401, 2001);
    }
}
