package io.github.lemnum.finance;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** HP+异常验收：统计趋势/按人员统计、长期计划（预设/待办/游标/状态机）、账本设置/角色矩阵/邀请/流水筛选。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class StatsPlanApiTests extends ApiTestSupport {

    private final String today = LocalDate.now().toString();
    private final String thisMonth = today.substring(0, 7);

    // ------------------------------------------------------------------ 统计

    @Test
    void statsTrendAndByOwnerOverHttp() {
        AdminSession admin = createAdmin("statsadm");
        String token = admin.token();
        Registered member = registerUser(token, "stats-member-user");
        String lid = createLedger(token, "统计验收之家", null);
        String base = "/api/ledgers/" + lid;

        String acct = str(map(okMap("POST", base + "/accounts",
                body("name", "储蓄卡", "type", "bank", "openingAmount", 1000000, "openingDate", today), token)
                .get("account")).get("id"));
        String cat = str(okMap("POST", base + "/categories",
                body("direction", "expense", "parentId", null, "name", "餐饮", "color", "#3366FF", "sortOrder", 1), token)
                .get("id"));
        String incCat = str(okMap("POST", base + "/categories",
                body("direction", "income", "parentId", null, "name", "工资", "color", "#00AA88", "sortOrder", 1), token)
                .get("id"));

        // 邀请成员入账本，用于按人员统计
        Map<String, Object> inv = okMap("POST", base + "/invites",
                body("inviteeType", "username", "inviteeValue", member.username(),
                        "presetRoleCode", "maintainer", "ttlHours", 24), token);
        okMap("POST", "/api/me/ledger-invites/" + inv.get("id") + "/accept", null, member.token());

        okMap("POST", base + "/records", body("businessType", "expense", "amount", 12000, "businessDate", today,
                "categoryId", cat, "fromAccountId", acct, "remark", "公共买菜"), token);
        okMap("POST", base + "/records", body("businessType", "income", "amount", 500000, "businessDate", today,
                "categoryId", incCat, "toAccountId", acct, "ownerUserId", member.userId()), token);
        okMap("POST", base + "/records", body("businessType", "expense", "amount", 30000, "businessDate", today,
                "categoryId", cat, "fromAccountId", acct, "ownerUserId", member.userId()), token);

        // ---- 按日趋势 ----
        Map<String, Object> dayTrend = okMap("GET", base + "/stats/trend?granularity=day&dateFrom=" + today
                + "&dateTo=" + today, null, token);
        assertThat(str(dayTrend.get("granularity"))).isEqualTo("day");
        assertThat(str(dayTrend.get("expenseBasis"))).isEqualTo("cash");
        List<Map<String, Object>> dayPoints = mapList(dayTrend.get("points"));
        assertThat(dayPoints).hasSize(1);
        assertThat(str(dayPoints.get(0).get("key"))).isEqualTo(today);
        assertThat(num(dayPoints.get(0).get("income"))).isEqualTo(500000);
        assertThat(num(dayPoints.get(0).get("expense"))).isEqualTo(42000);
        assertThat(num(dayPoints.get(0).get("net"))).isEqualTo(458000);

        // ---- 按月趋势（指定区间：本月 1 日 → 今天，仅 1 个点）----
        Map<String, Object> monthTrend = okMap("GET", base + "/stats/trend?granularity=month&dateFrom=" + thisMonth
                + "-01&dateTo=" + today, null, token);
        List<Map<String, Object>> monthPoints = mapList(monthTrend.get("points"));
        assertThat(monthPoints).hasSize(1);
        assertThat(str(monthPoints.get(0).get("key"))).isEqualTo(thisMonth);
        assertThat(num(monthPoints.get(0).get("income"))).isEqualTo(500000);
        assertThat(num(monthPoints.get(0).get("expense"))).isEqualTo(42000);

        // ---- 缺省参数：最近 12 个自然月连续补 0 ----
        Map<String, Object> defaultTrend = okMap("GET", base + "/stats/trend", null, token);
        assertThat(str(defaultTrend.get("granularity"))).isEqualTo("month");
        List<Map<String, Object>> defaultPoints = mapList(defaultTrend.get("points"));
        assertThat(defaultPoints).hasSize(12);
        assertThat(str(defaultPoints.get(0).get("key")))
                .isEqualTo(YearMonth.from(LocalDate.now()).minusMonths(11).toString());
        assertThat(str(defaultPoints.get(11).get("key"))).isEqualTo(thisMonth);
        assertThat(num(defaultPoints.get(0).get("income"))).isZero();
        assertThat(num(defaultPoints.get(0).get("expense"))).isZero();

        // 会计口径
        Map<String, Object> accTrend = okMap("GET", base + "/stats/trend?granularity=month&dateFrom=" + thisMonth
                + "-01&dateTo=" + today + "&expenseBasis=accounting", null, token);
        assertThat(str(accTrend.get("expenseBasis"))).isEqualTo("accounting");

        // 错误路径
        fail("GET", base + "/stats/trend?granularity=day&dateFrom=" + today, null, token, 400, 1018);
        fail("GET", base + "/stats/trend?granularity=day&dateFrom=2025-01-01&dateTo=2026-12-31", null, token, 400, 1018);
        fail("GET", base + "/stats/trend?granularity=month&dateFrom=2020-01-01&dateTo=" + today, null, token, 400, 1018);
        fail("GET", base + "/stats/trend?granularity=week", null, token, 400, 1018);

        // ---- 按人员统计 ----
        Map<String, Object> byOwner = okMap("GET", base + "/stats/by-owner?dateFrom=" + today + "&dateTo=" + today,
                null, token);
        assertThat(str(byOwner.get("expenseBasis"))).isEqualTo("cash");
        List<Map<String, Object>> owners = mapList(byOwner.get("items"));
        assertThat(owners).hasSize(2);
        // 按 expense DESC 排序：成员(30000) 在公共支出(12000) 之前
        Map<String, Object> first = owners.get(0);
        assertThat(str(first.get("ownerUserId"))).isEqualTo(member.userId());
        assertThat(str(first.get("ownerName"))).isNotBlank();
        assertThat(num(first.get("income"))).isEqualTo(500000);
        assertThat(num(first.get("expense"))).isEqualTo(30000);
        assertThat(num(first.get("net"))).isEqualTo(470000);
        assertThat(num(first.get("recordCount"))).isEqualTo(1);
        Map<String, Object> publicRow = owners.get(1);
        assertThat(publicRow.get("ownerUserId")).isNull();
        assertThat(str(publicRow.get("ownerName"))).isEqualTo("公共支出");
        assertThat(num(publicRow.get("income"))).isZero();
        assertThat(num(publicRow.get("expense"))).isEqualTo(12000);
        assertThat(num(publicRow.get("net"))).isEqualTo(-12000);
        assertThat(num(publicRow.get("recordCount"))).isEqualTo(1);

        Map<String, Object> byOwnerAcc = okMap("GET", base + "/stats/by-owner?expenseBasis=accounting", null, token);
        assertThat(str(byOwnerAcc.get("expenseBasis"))).isEqualTo("accounting");
        assertThat(mapList(byOwnerAcc.get("items"))).hasSize(2);

        // 非成员不可读统计
        Registered outsider = registerUser(token, "stats-outsider");
        fail("GET", base + "/stats/trend", null, outsider.token(), 404, 4001);
        fail("GET", base + "/stats/by-owner", null, outsider.token(), 404, 4001);
    }

    // ------------------------------------------------------------------ 长期计划

    @Test
    void planPresetPendingAndCursorOverHttp() {
        AdminSession admin = createAdmin("planadm");
        String token = admin.token();
        String lid = createLedger(token, "计划验收之家", null);
        String base = "/api/ledgers/" + lid;

        Map<String, Object> acctRes = okMap("POST", base + "/accounts",
                body("name", "工资卡", "type", "bank", "openingAmount", 1000000, "openingDate", today), token);
        String acct = str(map(acctRes.get("account")).get("id"));
        String rentCat = str(okMap("POST", base + "/categories",
                body("direction", "expense", "parentId", null, "name", "房租", "color", "#f59e0b", "sortOrder", 1), token)
                .get("id"));

        Map<String, Object> created = okMap("POST", base + "/plans",
                body("name", "房租", "direction", "expense", "period", "month", "periodNo", 1,
                        "totalPeriods", 3, "remindEnabled", true,
                        "first", body("amount", 30000, "businessDate", today,
                                "categoryId", rentCat, "accountId", acct, "remark", "首期")), token);
        Map<String, Object> plan = map(created.get("plan"));
        Map<String, Object> pending = map(created.get("pending"));
        String planId = str(plan.get("id"));
        String pend1 = str(pending.get("id"));
        assertThat(str(plan.get("status"))).isEqualTo("active");
        assertThat(num(plan.get("periodNo"))).isEqualTo(1);
        assertThat(num(pending.get("periodNo"))).isEqualTo(1);
        assertThat(str(pending.get("status"))).isEqualTo("pending");
        assertThat(map(plan.get("currentPending"))).isNotNull();

        // 列表与筛选
        assertThat(okList("GET", base + "/plans", null, token)).hasSize(1);
        assertThat(okList("GET", base + "/plans?status=active", null, token)).hasSize(1);
        assertThat(okList("GET", base + "/plans?status=ended", null, token)).isEmpty();
        assertThat(str(okMap("GET", base + "/plans/" + planId, null, token).get("name"))).isEqualTo("房租");
        fail("GET", base + "/plans/NOPE", null, token, 404, 4007);

        // 参数校验
        fail("POST", base + "/plans", body("name", "坏计划", "direction", "expense", "period", "week",
                "first", body("amount", 100, "businessDate", today, "categoryId", rentCat, "accountId", acct)),
                token, 400, 1005);
        fail("POST", base + "/plans", body("name", "坏计划", "direction", "expense", "period", "month",
                "periodNo", 5, "totalPeriods", 3,
                "first", body("amount", 100, "businessDate", today, "categoryId", rentCat, "accountId", acct)),
                token, 400, 1013);
        fail("POST", base + "/plans", body("name", "坏计划", "direction", "expense", "period", "month",
                "first", body("amount", 0, "businessDate", today, "categoryId", rentCat, "accountId", acct)),
                token, 400, 1002);

        // ---- 按期预设 ----
        Map<String, Object> preset = okMap("POST", base + "/plans/" + planId + "/presets",
                body("periodNo", 3, "occurrenceNo", null, "amount", 40000, "remark", "第三期涨价"), token);
        String presetId = str(preset.get("id"));
        assertThat(num(preset.get("periodNo"))).isEqualTo(3);
        assertThat(num(preset.get("amount"))).isEqualTo(40000);
        assertThat(str(preset.get("remark"))).isEqualTo("第三期涨价");

        fail("POST", base + "/plans/" + planId + "/presets", body("periodNo", 3, "amount", 1), token, 409, 5002);
        fail("POST", base + "/plans/" + planId + "/presets",
                body("occurrenceNo", 3, "amount", 1), token, 400, 1013);
        fail("POST", base + "/plans/" + planId + "/presets", body("periodNo", 4, "amount", 1), token, 400, 1013);
        fail("POST", base + "/plans/NOPE/presets", body("periodNo", 2, "amount", 1), token, 404, 4007);

        assertThat(okList("GET", base + "/plans/" + planId + "/presets", null, token)).hasSize(1);

        Map<String, Object> presetUpdated = okMap("PUT", base + "/plans/" + planId + "/presets/" + presetId,
                body("periodNo", 3, "amount", 41000, "remark", "再改"), token);
        assertThat(num(presetUpdated.get("amount"))).isEqualTo(41000);
        assertThat(str(presetUpdated.get("remark"))).isEqualTo("再改");
        fail("PUT", base + "/plans/" + planId + "/presets/" + presetId,
                body("periodNo", 2, "amount", 41000), token, 400, 1019);
        fail("PUT", base + "/plans/" + planId + "/presets/NOPE", body("periodNo", 3, "amount", 1), token, 404, 4007);

        // ---- 待办修改 ----
        Map<String, Object> pendingPatched = okMap("PATCH", base + "/pendings/" + pend1,
                body("amount", 31000, "remark", "本月加租"), token);
        assertThat(num(pendingPatched.get("amount"))).isEqualTo(31000);
        assertThat(str(pendingPatched.get("remark"))).isEqualTo("本月加租");
        fail("PATCH", base + "/pendings/" + pend1, body("businessDate", "2026-13-40"), token, 400, 1003);
        fail("PATCH", base + "/pendings/NOPE", body("amount", 1), token, 404, 4007);

        // ---- 计划字段修改 ----
        Map<String, Object> planPatched = okMap("PATCH", base + "/plans/" + planId,
                body("remindEnabled", false, "name", "房租（月付）"), token);
        assertThat(planPatched.get("remindEnabled")).isEqualTo(false);
        assertThat(str(planPatched.get("name"))).isEqualTo("房租（月付）");
        fail("PATCH", base + "/plans/" + planId, body("totalPeriods", 0), token, 400, 1013);
        fail("PATCH", base + "/plans/" + planId, body("periodNo", 9), token, 400, 1013);
        fail("PATCH", base + "/plans/NOPE", body("name", "无"), token, 404, 4007);

        // ---- 确认首期 → 继承生成第 2 期 ----
        Map<String, Object> confirmed = okMap("POST", base + "/pendings/" + pend1 + "/confirm", body(), token);
        assertThat(num(map(confirmed.get("record")).get("amount"))).isEqualTo(31000);
        assertThat(str(map(confirmed.get("record")).get("planId"))).isEqualTo(planId);
        Map<String, Object> next1 = map(confirmed.get("nextPending"));
        assertThat(next1).isNotNull();
        assertThat(num(next1.get("periodNo"))).isEqualTo(2);
        assertThat(num(next1.get("amount"))).isEqualTo(31000);
        assertThat(map(next1.get("source")).get("usedPreset")).isEqualTo(false);
        assertThat(num(map(confirmed.get("plan")).get("periodNo"))).isEqualTo(2);
        String pend2 = str(next1.get("id"));

        List<Map<String, Object>> activePendings = okList("GET", base + "/pendings?planId=" + planId, null, token);
        assertThat(activePendings).hasSize(1);
        assertThat(str(activePendings.get(0).get("id"))).isEqualTo(pend2);

        // ---- 跳过第 2 期 → 命中第 3 期预设 ----
        Map<String, Object> skipped = okMap("POST", base + "/pendings/" + pend2 + "/skip", null, token);
        assertThat(str(map(skipped.get("skipped")).get("status"))).isEqualTo("skipped");
        Map<String, Object> next2 = map(skipped.get("nextPending"));
        assertThat(next2).isNotNull();
        assertThat(num(next2.get("periodNo"))).isEqualTo(3);
        assertThat(num(next2.get("amount"))).isEqualTo(41000);
        assertThat(map(next2.get("source")).get("usedPreset")).isEqualTo(true);
        assertThat(str(map(next2.get("source")).get("presetId"))).isEqualTo(presetId);
        String pend3 = str(next2.get("id"));

        // ---- 暂停 → 冻结不可改 → 恢复 → 结束 ----
        okMap("POST", base + "/plans/" + planId + "/pause", null, token);
        List<Map<String, Object>> frozen = okList("GET", base + "/pendings?planId=" + planId, null, token);
        assertThat(frozen).hasSize(1);
        assertThat(str(frozen.get(0).get("status"))).isEqualTo("frozen");
        fail("PATCH", base + "/pendings/" + pend3, body("amount", 1), token, 409, 5004);
        fail("POST", base + "/pendings/" + pend3 + "/confirm", body(), token, 409, 5004);
        fail("POST", base + "/plans/" + planId + "/pause", null, token, 409, 5005);
        Map<String, Object> resumed = okMap("POST", base + "/plans/" + planId + "/resume", null, token);
        assertThat(str(resumed.get("status"))).isEqualTo("active");

        // 删除预设（逻辑删，释放目标键）
        okEmpty("DELETE", base + "/plans/" + planId + "/presets/" + presetId, null, token);
        fail("DELETE", base + "/plans/" + planId + "/presets/" + presetId, null, token, 404, 4007);
        assertThat(okList("GET", base + "/plans/" + planId + "/presets", null, token)).isEmpty();
        // 释放后可重建同目标键预设
        okMap("POST", base + "/plans/" + planId + "/presets", body("periodNo", 3, "amount", 42000), token);

        Map<String, Object> ended = okMap("POST", base + "/plans/" + planId + "/end", null, token);
        assertThat(str(ended.get("status"))).isEqualTo("ended");
        assertThat(ended.get("currentPending")).isNull();
        assertThat(okMap("POST", base + "/plans/" + planId + "/end", null, token).get("status")).isEqualTo("ended");
        fail("PATCH", base + "/plans/" + planId, body("name", "已结束不可改"), token, 409, 5005);
        fail("POST", base + "/plans/" + planId + "/resume", null, token, 409, 5005);
        assertThat(okList("GET", base + "/pendings?planId=" + planId, null, token)).isEmpty();
        assertThat(okList("GET", base + "/pendings?planId=" + planId + "&status=all", null, token)).hasSize(3);

        // 已入账流水可按 planId 筛选
        List<Map<String, Object>> planRecords = mapList(
                okMap("GET", base + "/records?planId=" + planId, null, token).get("items"));
        assertThat(planRecords).hasSize(1);
        assertThat(num(planRecords.get(0).get("amount"))).isEqualTo(31000);

        // 计划/预算不写 ledger_event
        List<Map<String, Object>> events = mapList(
                okMap("GET", base + "/events?size=100", null, token).get("items"));
        for (Map<String, Object> ev : events) {
            assertThat(str(ev.get("action"))).isNotIn("plan.create", "plan.update", "pending.confirm", "pending.skip");
        }
    }

    // ------------------------------------------------------------------ 账本设置 / 角色 / 邀请 / 流水筛选

    @Test
    void ledgerSettingsRolesInvitesAndRecordsFilters() {
        AdminSession admin = createAdmin("ledgersetadm");
        String token = admin.token();
        Registered member = registerUser(token, "ledger-settings-invitee");
        Registered outsider = registerUser(token, "ledger-settings-outsider");
        String lid = createLedger(token, "设置验收之家", null);
        String base = "/api/ledgers/" + lid;

        // ---- 账本改名与不可变字段 ----
        Map<String, Object> view = okMap("GET", base, null, token);
        assertThat(str(view.get("name"))).isEqualTo("设置验收之家");
        assertThat(view.get("isOwner")).isEqualTo(true);
        assertThat(mapList(view.get("permissions"))).hasSize(13);
        assertThat(str(okMap("PATCH", base, body("name", "改名之家"), token).get("name"))).isEqualTo("改名之家");
        fail("PATCH", base, body("name", "x".repeat(33)), token, 400, 1004);
        fail("PATCH", base, body("currency", "USD"), token, 400, 1019);

        // ---- 角色矩阵 ----
        Map<String, Object> roles = okMap("GET", base + "/roles", null, token);
        List<Map<String, Object>> roleList = mapList(roles.get("roles"));
        assertThat(roleList).hasSize(2);
        assertThat(roleList).extracting(r -> str(r.get("roleCode"))).containsExactly("maintainer", "auditor");
        for (Map<String, Object> r : roleList) {
            assertThat(mapList(r.get("permissions"))).hasSize(8);
        }
        Map<String, Object> auditorRole = roleList.get(1);
        assertThat(mapList(auditorRole.get("permissions"))).allMatch(p -> Boolean.FALSE.equals(p.get("allow")));

        Map<String, Object> toggled = okMap("PUT", base + "/roles/maintainer/permissions/tag.write",
                body("allow", 0), token);
        assertThat(str(toggled.get("roleCode"))).isEqualTo("maintainer");
        assertThat(mapList(toggled.get("permissions"))).anyMatch(p ->
                "tag.write".equals(p.get("permCode")) && Boolean.FALSE.equals(p.get("allow")));
        Map<String, Object> restored = okMap("PUT", base + "/roles/maintainer/permissions/tag.write",
                body("allow", 1), token);
        assertThat(mapList(restored.get("permissions"))).anyMatch(p ->
                "tag.write".equals(p.get("permCode")) && Boolean.TRUE.equals(p.get("allow")));

        fail("PUT", base + "/roles/auditor/permissions/record.write", body("allow", 1), token, 400, 1016);
        fail("PUT", base + "/roles/ghost/permissions/record.write", body("allow", 1), token, 400, 1015);
        fail("PUT", base + "/roles/maintainer/permissions/not.a.perm", body("allow", 1), token, 400, 1016);

        // ---- 账本邀请：创建 / 列表 / 撤销 ----
        Map<String, Object> invite = okMap("POST", base + "/invites",
                body("inviteeType", "username", "inviteeValue", member.username().toUpperCase(),
                        "presetRoleCode", "auditor", "ttlHours", 24, "remark", "小明"), token);
        String inviteId = str(invite.get("id"));
        assertThat(str(invite.get("status"))).isEqualTo("pending");
        assertThat(str(invite.get("inviteeValue"))).isEqualTo(member.username().toLowerCase());
        assertThat(str(invite.get("presetRoleCode"))).isEqualTo("auditor");
        assertThat(str(invite.get("remark"))).isEqualTo("小明");
        assertThat(str(invite.get("presetRoleName"))).isNotBlank();

        fail("POST", base + "/invites", body("inviteeType", "username", "inviteeValue", member.username(),
                "presetRoleCode", "auditor"), token, 409, 5002);
        fail("POST", base + "/invites", body("inviteeType", "username", "inviteeValue", member.username(),
                "presetRoleCode", "owner"), token, 400, 1015);
        fail("POST", base + "/invites", body("inviteeType", "phone", "inviteeValue", "12345",
                "presetRoleCode", "auditor"), token, 400, 1017);
        fail("POST", base + "/invites", body("inviteeType", "username", "inviteeValue", member.username(),
                "presetRoleCode", "auditor", "ttlHours", 1000), token, 400, 1001);
        fail("POST", base + "/invites", body("inviteeType", "username", "inviteeValue", member.username(),
                "presetRoleCode", "auditor", "remark", "x".repeat(21)), token, 400, 1004);

        assertThat(okList("GET", base + "/invites?status=pending", null, token))
                .extracting(i -> str(i.get("id"))).contains(inviteId);
        assertThat(okList("GET", base + "/invites?status=all", null, token))
                .extracting(i -> str(i.get("id"))).contains(inviteId);
        assertThat(okList("GET", base + "/invites?status=revoked", null, token)).isEmpty();

        Map<String, Object> revoked = okMap("POST", base + "/invites/" + inviteId + "/revoke", null, token);
        assertThat(str(revoked.get("status"))).isEqualTo("revoked");
        fail("POST", base + "/invites/" + inviteId + "/revoke", null, token, 409, 5003);
        fail("POST", base + "/invites/NOPE/revoke", null, token, 404, 4008);

        // 受邀人视角：列表不含 remark；撤销后不再出现
        assertThat(okList("GET", "/api/me/ledger-invites", null, member.token()))
                .noneMatch(i -> inviteId.equals(str(i.get("id"))));

        Map<String, Object> invite2 = okMap("POST", base + "/invites",
                body("inviteeType", "username", "inviteeValue", member.username(),
                        "presetRoleCode", "auditor", "ttlHours", 24), token);
        String invite2Id = str(invite2.get("id"));
        List<Map<String, Object>> mine = okList("GET", "/api/me/ledger-invites", null, member.token());
        Map<String, Object> mineRow = mine.stream().filter(i -> invite2Id.equals(str(i.get("id"))))
                .findFirst().orElseThrow();
        assertThat(mineRow).doesNotContainKey("remark");
        assertThat(str(mineRow.get("ledgerName"))).isEqualTo("改名之家");

        Map<String, Object> accepted = okMap("POST", "/api/me/ledger-invites/" + invite2Id + "/accept",
                null, member.token());
        assertThat(str(map(accepted.get("member")).get("roleCode"))).isEqualTo("auditor");
        assertThat(str(map(accepted.get("ledger")).get("id"))).isEqualTo(lid);
        fail("POST", "/api/me/ledger-invites/" + invite2Id + "/accept", null, member.token(), 409, 5003);

        // 非 owner 的 owner-only 操作 → 403/3007
        fail("GET", base + "/invites", null, member.token(), 403, 3007);
        fail("PATCH", base, body("name", "成员改名"), member.token(), 403, 3007);
        fail("PUT", base + "/roles/maintainer/permissions/tag.write", body("allow", 0), member.token(), 403, 3007);
        // 成员可读角色矩阵
        assertThat(mapList(okMap("GET", base + "/roles", null, member.token()).get("roles"))).hasSize(2);
        // 非成员一律 404/4001
        fail("GET", base + "/roles", null, outsider.token(), 404, 4001);
        fail("GET", base + "/tags", null, outsider.token(), 404, 4001);
        fail("GET", base + "/records", null, outsider.token(), 404, 4001);

        // ---- 流水筛选与逻辑单详情 ----
        Map<String, Object> acctRes = okMap("POST", base + "/accounts",
                body("name", "招行卡", "type", "bank", "openingAmount", 1000000, "openingDate", today), token);
        String acct = str(map(acctRes.get("account")).get("id"));
        String cat = str(okMap("POST", base + "/categories",
                body("direction", "expense", "parentId", null, "name", "餐饮", "color", "#3366FF", "sortOrder", 1), token)
                .get("id"));
        String incCat = str(okMap("POST", base + "/categories",
                body("direction", "income", "parentId", null, "name", "工资", "color", "#00AA88", "sortOrder", 1), token)
                .get("id"));
        String tag = str(okMap("POST", base + "/tags", body("name", "孩子", "color", "#00AA88"), token).get("id"));

        String expId = str(okMap("POST", base + "/records",
                body("businessType", "expense", "amount", 12000, "businessDate", today,
                        "categoryId", cat, "fromAccountId", acct, "tagIds", List.of(tag), "remark", "孩子午饭"), token)
                .get("logicalRecordId"));
        String incId = str(okMap("POST", base + "/records",
                body("businessType", "income", "amount", 5000, "businessDate", today,
                        "categoryId", incCat, "toAccountId", acct, "remark", "红包"), token).get("logicalRecordId"));

        assertThat(mapList(okMap("GET", base + "/records?keyword=午饭", null, token).get("items"))).hasSize(1);
        assertThat(mapList(okMap("GET", base + "/records?keyword=不存在", null, token).get("items"))).isEmpty();
        assertThat(mapList(okMap("GET", base + "/records?businessType=income", null, token).get("items"))).hasSize(1);
        assertThat(mapList(okMap("GET", base + "/records?businessType=income,expense", null, token).get("items")))
                .hasSize(2);
        assertThat(mapList(okMap("GET", base + "/records?tagId=" + tag, null, token).get("items"))).hasSize(1);
        // 期初流水也归属公共支出且影响账户，共 3 条
        assertThat(mapList(okMap("GET", base + "/records?ownerUserId=public", null, token).get("items"))).hasSize(3);
        assertThat(mapList(okMap("GET", base + "/records?accountId=" + acct, null, token).get("items"))).hasSize(3);
        assertThat(mapList(okMap("GET", base + "/records?categoryId=" + cat, null, token).get("items"))).hasSize(1);
        assertThat(mapList(okMap("GET", base + "/records?businessType=opening", null, token).get("items"))).hasSize(1);
        assertThat(mapList(okMap("GET", base + "/records?dateFrom=" + LocalDate.now().plusDays(1)
                + "&dateTo=" + LocalDate.now().plusDays(2), null, token).get("items"))).isEmpty();
        Map<String, Object> pageOut = okMap("GET", base + "/records?page=99&size=10", null, token);
        assertThat(mapList(pageOut.get("items"))).isEmpty();
        assertThat(okMap("GET", base + "/records?scope=all&size=100", null, token)).isNotNull();

        Map<String, Object> detail = okMap("GET", base + "/records/" + expId, null, token);
        assertThat(num(map(detail.get("effective")).get("amount"))).isEqualTo(12000);
        assertThat(num(detail.get("refundedAmount"))).isZero();
        assertThat(num(detail.get("refundableAmount"))).isEqualTo(12000);
        assertThat(mapList(detail.get("refunds"))).isEmpty();
        assertThat(mapList(detail.get("history"))).hasSize(1);
        fail("GET", base + "/records/NOPE", null, token, 404, 4002);

        // 删除 = 仅冲红；详情 effective=null，history 多一组
        Map<String, Object> deletedRes = okMap("DELETE", base + "/records/" + incId, null, token);
        assertThat(num(map(deletedRes.get("reversal")).get("amount"))).isEqualTo(-5000);
        assertThat(str(map(deletedRes.get("reversal")).get("recordRole"))).isEqualTo("reversal");
        Map<String, Object> deleted = okMap("GET", base + "/records/" + incId, null, token);
        assertThat(deleted.get("effective")).isNull();
        assertThat(mapList(deleted.get("history"))).hasSize(2);
        assertThat(deleted.get("refundableAmount")).isNull();
        fail("DELETE", base + "/records/" + incId, null, token, 404, 4002);

        // 审计事件包含设置/角色/邀请动作
        List<Map<String, Object>> events = mapList(okMap("GET", base + "/events?size=100", null, token).get("items"));
        assertThat(events).extracting(e -> str(e.get("action")))
                .contains("ledger.settings.write", "role.permission.write", "member.invite",
                        "member.invite.revoke", "member.join");
    }
}
