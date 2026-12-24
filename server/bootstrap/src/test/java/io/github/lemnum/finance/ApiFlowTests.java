package io.github.lemnum.finance;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lemnum.finance.application.domain.JsonUtil;
import io.github.lemnum.finance.application.domain.Security;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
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
 * 端到端接口验收：登录 → 模板/建账 → 账户/期初 → 记账/冲红更正/退款 → 负债三口径 →
 * 资产只卖不买/提取差额 → 计划滚动/预设/暂停/结束 → 预算 → 统计口径/首页/链校验 →
 * 普通用户权限/归档 → 管理端配置与注册邀请。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ApiFlowTests {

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
            if (json != null) {
                b.method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            } else {
                b.method(method, HttpRequest.BodyPublishers.noBody());
            }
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

    private static long num(Object o) {
        return ((Number) o).longValue();
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Map<String, Object> body(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private static Map<String, Object> findByName(List<Map<String, Object>> list, String name) {
        return list.stream().filter(m -> name.equals(m.get("name"))).findFirst()
                .orElseThrow(() -> new AssertionError("未找到 " + name + " in " + list));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> findNode(List<Map<String, Object>> tree, String name) {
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

    @Test
    void 核心业务全流程() {
        String today = LocalDate.now().toString();
        String monthKey = today.substring(0, 7);
        long now = System.currentTimeMillis();

        // ---------- 0. 准备平台管理员，走密码登录 ----------
        jdbc.update("INSERT INTO sys_user(id, username, nickname, status, register_source, registered_at, activated_at) "
                + "VALUES ('u_test_admin','testadmin','管理员','active','admin',?,?)", now, now);
        jdbc.update("INSERT INTO sys_user_identity(id, user_id, provider, identifier, credential, allow_login, verified, verified_at, created_at) "
                + "VALUES ('id_test_admin_pw','u_test_admin','password','u_test_admin',?,1,1,?,?)",
                Security.hashPassword("Admin12345"), now, now);
        jdbc.update("INSERT INTO sys_user_role(id, user_id, role_id, granted_by_user_id, granted_at) VALUES (?,?,?,?,?)",
                "ur_test_admin", "u_test_admin", "role_admin", null, now);

        Map<String, Object> login = okMap("POST", "/api/auth/login/password",
                body("username", "testadmin", "password", "Admin12345"), null);
        String admin = str(login.get("token"));
        assertThat(admin).isNotBlank();

        // ---------- 1. 类别模板种子（V3） ----------
        List<Map<String, Object>> templates = okList("GET", "/api/category-templates", null, admin);
        Map<String, Object> tpl = templates.stream().filter(m -> "family_default".equals(m.get("templateKey")))
                .findFirst().orElseThrow();
        assertThat(str(tpl.get("templateName"))).isEqualTo("家庭常用");
        assertThat(num(tpl.get("categoryCount"))).isEqualTo(28);
        Map<String, Object> tplDetail = okMap("GET", "/api/category-templates/family_default", null, admin);
        assertThat(mapList(tplDetail.get("income"))).hasSize(6);
        assertThat(mapList(tplDetail.get("expense"))).hasSize(10);
        assertThat(findNode(mapList(tplDetail.get("expense")), "餐饮")).isNotNull();

        // ---------- 2. 建账（套用模板） ----------
        Map<String, Object> led = okMap("POST", "/api/ledgers",
                body("name", "验收之家", "templateKey", "family_default"), admin);
        String lid = str(led.get("id"));
        assertThat(led.get("isOwner")).isEqualTo(true);
        assertThat(mapList(led.get("permissions"))).hasSize(13);

        Map<String, Object> cats = okMap("GET", "/api/ledgers/" + lid + "/categories", null, admin);
        Map<String, Object> mealsNode = findNode(mapList(cats.get("expense")), "三餐");
        Map<String, Object> rentNode = findNode(mapList(cats.get("expense")), "房租房贷");
        assertThat(mealsNode).isNotNull();
        assertThat(rentNode).isNotNull();
        String meals = str(mealsNode.get("id"));
        String rentCat = str(rentNode.get("id"));
        assertThat(findNode(mapList(cats.get("income")), "工资")).isNotNull();

        // 不用模板建账 + 手动套用模板（幂等）
        Map<String, Object> led2 = okMap("POST", "/api/ledgers", body("name", "空账本"), admin);
        String lid2 = str(led2.get("id"));
        Map<String, Object> applied = okMap("POST", "/api/ledgers/" + lid2 + "/categories/apply-template",
                body("templateKey", "family_default"), admin);
        assertThat(num(applied.get("created"))).isEqualTo(28);
        assertThat(num(applied.get("skipped"))).isEqualTo(0);
        Map<String, Object> applied2 = okMap("POST", "/api/ledgers/" + lid2 + "/categories/apply-template",
                body("templateKey", "family_default"), admin);
        assertThat(num(applied2.get("created"))).isEqualTo(0);
        assertThat(num(applied2.get("skipped"))).isEqualTo(28);

        // ---------- 3. 账户与期初（含信用卡负余额） ----------
        Map<String, Object> bankRes = okMap("POST", "/api/ledgers/" + lid + "/accounts",
                body("name", "招行储蓄卡", "type", "bank", "openingAmount", 1000000, "openingDate", today), admin);
        String acctBank = str(map(bankRes.get("account")).get("id"));
        assertThat(num(map(bankRes.get("account")).get("balance"))).isEqualTo(1000000);
        assertThat(bankRes.get("openingRecord")).isNotNull();

        Map<String, Object> cardRes = okMap("POST", "/api/ledgers/" + lid + "/accounts",
                body("name", "信用卡", "type", "credit_card", "creditLimit", 5000000,
                        "openingAmount", -200000, "openingDate", today), admin);
        String acctCard = str(map(cardRes.get("account")).get("id"));
        assertThat(num(map(cardRes.get("account")).get("balance"))).isEqualTo(-200000);

        // ---------- 4. 记一笔 → 修改（冲红 + 更正）→ 退款与限额 ----------
        Map<String, Object> rec1 = okMap("POST", "/api/ledgers/" + lid + "/records",
                body("businessType", "expense", "amount", 12000, "businessDate", today,
                        "categoryId", meals, "fromAccountId", acctBank, "remark", "午饭"), admin);
        String r1 = str(rec1.get("logicalRecordId"));
        assertThat(rec1.get("recordRole")).isEqualTo("normal");

        Map<String, Object> mod = okMap("PUT", "/api/ledgers/" + lid + "/records/" + r1,
                body("businessType", "expense", "amount", 15000, "businessDate", today,
                        "categoryId", meals, "fromAccountId", acctBank, "remark", "午饭+饮料"), admin);
        assertThat(num(map(mod.get("reversal")).get("amount"))).isEqualTo(-12000);
        assertThat(num(map(mod.get("correction")).get("amount"))).isEqualTo(15000);
        assertThat(mod.get("periodShifted")).isEqualTo(false);

        Map<String, Object> detail = okMap("GET", "/api/ledgers/" + lid + "/records/" + r1, null, admin);
        assertThat(num(map(detail.get("effective")).get("amount"))).isEqualTo(15000);
        assertThat(mapList(detail.get("history"))).hasSize(2);

        Map<String, Object> refund = okMap("POST", "/api/ledgers/" + lid + "/records",
                body("businessType", "refund", "amount", 2000, "businessDate", today, "refundOf", r1), admin);
        assertThat(str(refund.get("categoryId"))).isEqualTo(meals);
        assertThat(str(refund.get("businessType"))).isEqualTo("refund");
        fail("POST", "/api/ledgers/" + lid + "/records",
                body("businessType", "refund", "amount", 13001, "businessDate", today, "refundOf", r1),
                admin, 400, 1010);
        fail("DELETE", "/api/ledgers/" + lid + "/records/" + r1, null, admin, 400, 1010);

        // ---------- 5. 负债：存量 opening + 还款三口径 + 新借入 borrow ----------
        Map<String, Object> liabRes = okMap("POST", "/api/ledgers/" + lid + "/liabilities",
                body("name", "房贷", "liabilityType", "mortgage", "principal", 1000000,
                        "mode", "opening", "startDate", "2025-01-01", "endDate", "2055-01-01",
                        "businessDate", today), admin);
        String liab1 = str(map(liabRes.get("liability")).get("id"));
        assertThat(num(map(liabRes.get("liability")).get("remainingPrincipal"))).isEqualTo(1000000);

        Map<String, Object> repay = okMap("POST", "/api/ledgers/" + lid + "/records",
                body("businessType", "expense", "amount", 50000, "principalAmount", 30000,
                        "interestAmount", 20000, "businessDate", today, "categoryId", rentCat,
                        "fromAccountId", acctBank, "liabilityId", liab1, "remark", "12月房贷"), admin);
        assertThat(str(repay.get("liabilityId"))).isEqualTo(liab1);
        Map<String, Object> liabAfter = okMap("GET", "/api/ledgers/" + lid + "/liabilities/" + liab1, null, admin);
        assertThat(num(liabAfter.get("remainingPrincipal"))).isEqualTo(970000);

        fail("POST", "/api/ledgers/" + lid + "/records",
                body("businessType", "expense", "amount", 980000, "principalAmount", 980000,
                        "interestAmount", 0, "businessDate", today, "categoryId", rentCat,
                        "fromAccountId", acctBank, "liabilityId", liab1), admin, 400, 1009);

        Map<String, Object> borrowRes = okMap("POST", "/api/ledgers/" + lid + "/liabilities",
                body("name", "车贷", "liabilityType", "car_loan", "principal", 100000, "mode", "borrow",
                        "accountId", acctBank, "businessDate", today), admin);
        String liab2 = str(map(borrowRes.get("liability")).get("id"));
        assertThat(num(map(borrowRes.get("liability")).get("remainingPrincipal"))).isEqualTo(100000);

        // ---------- 6. 资产：买入 → 分批提取（收益 / 亏损标记） ----------
        Map<String, Object> assetRes = okMap("POST", "/api/ledgers/" + lid + "/assets",
                body("name", "稳健理财A", "assetType", "wealth", "costAmount", 100000,
                        "totalUnits", 100, "accountId", acctBank, "businessDate", today), admin);
        String assetId = str(map(assetRes.get("asset")).get("id"));
        assertThat(num(map(assetRes.get("asset")).get("remainingUnits"))).isEqualTo(100);

        Map<String, Object> ex1 = okMap("POST", "/api/ledgers/" + lid + "/assets/" + assetId + "/extract",
                body("units", 20, "receivedAmount", 25000, "businessDate", today, "accountId", acctBank), admin);
        assertThat(num(map(ex1.get("asset")).get("remainingUnits"))).isEqualTo(80);
        assertThat(num(map(ex1.get("asset")).get("remainingCost"))).isEqualTo(80000);
        assertThat(num(map(ex1.get("transferRecord")).get("amount"))).isEqualTo(20000);
        assertThat(num(map(ex1.get("diffRecord")).get("amount"))).isEqualTo(5000);
        assertThat(str(map(ex1.get("diffRecord")).get("businessType"))).isEqualTo("income");

        Map<String, Object> ex2 = okMap("POST", "/api/ledgers/" + lid + "/assets/" + assetId + "/extract",
                body("units", 80, "receivedAmount", 70000, "businessDate", today, "accountId", acctBank), admin);
        assertThat(str(map(ex2.get("asset")).get("status"))).isEqualTo("sold");
        assertThat(num(map(ex2.get("asset")).get("remainingUnits"))).isEqualTo(0);
        assertThat(str(map(ex2.get("diffRecord")).get("businessType"))).isEqualTo("expense");
        assertThat(str(map(ex2.get("diffRecord")).get("specialFlag"))).isEqualTo("investment_loss");

        Map<String, Object> lossPage = okMap("GET", "/api/ledgers/" + lid + "/records?specialFlag=investment_loss", null, admin);
        assertThat(mapList(lossPage.get("items"))).hasSize(1);

        // ---------- 7. 长期计划：首期待办 → 预设覆盖 → 跳过继承 → 暂停/恢复/结束 ----------
        Map<String, Object> planRes = okMap("POST", "/api/ledgers/" + lid + "/plans",
                body("name", "房租", "direction", "expense", "period", "month", "periodNo", 1,
                        "occurrenceNo", 1, "totalPeriods", 3, "remindEnabled", true,
                        "first", body("amount", 30000, "businessDate", today,
                                "categoryId", rentCat, "accountId", acctBank)), admin);
        String planId = str(map(planRes.get("plan")).get("id"));
        String pend1 = str(map(planRes.get("pending")).get("id"));
        assertThat(map(map(planRes.get("plan")).get("currentPending"))).isNotNull();
        assertThat(num(map(planRes.get("pending")).get("periodNo"))).isEqualTo(1);

        okMap("POST", "/api/ledgers/" + lid + "/plans/" + planId + "/presets",
                body("periodNo", 2, "occurrenceNo", null, "amount", 32000, "remark", "涨价"), admin);

        Map<String, Object> conf = okMap("POST", "/api/ledgers/" + lid + "/pendings/" + pend1 + "/confirm",
                body(), admin);
        assertThat(num(map(conf.get("record")).get("amount"))).isEqualTo(30000);
        Map<String, Object> next1 = map(conf.get("nextPending"));
        assertThat(next1).isNotNull();
        assertThat(num(next1.get("periodNo"))).isEqualTo(2);
        assertThat(num(next1.get("amount"))).isEqualTo(32000);
        assertThat(map(next1.get("source")).get("usedPreset")).isEqualTo(true);
        assertThat(num(map(conf.get("plan")).get("periodNo"))).isEqualTo(2);
        String pend2 = str(next1.get("id"));

        Map<String, Object> skipRes = okMap("POST", "/api/ledgers/" + lid + "/pendings/" + pend2 + "/skip",
                null, admin);
        assertThat(str(map(skipRes.get("skipped")).get("status"))).isEqualTo("skipped");
        Map<String, Object> next2 = map(skipRes.get("nextPending"));
        assertThat(next2).isNotNull();
        assertThat(num(next2.get("periodNo"))).isEqualTo(3);
        assertThat(num(next2.get("amount"))).isEqualTo(30000);
        assertThat(map(next2.get("source")).get("usedPreset")).isEqualTo(false);
        String pend3 = str(next2.get("id"));

        Map<String, Object> paused = okMap("POST", "/api/ledgers/" + lid + "/plans/" + planId + "/pause", null, admin);
        assertThat(str(paused.get("status"))).isEqualTo("paused");
        List<Map<String, Object>> frozen = okList("GET", "/api/ledgers/" + lid + "/pendings?planId=" + planId, null, admin);
        assertThat(frozen).hasSize(1);
        assertThat(str(frozen.get(0).get("status"))).isEqualTo("frozen");
        assertThat(str(frozen.get(0).get("id"))).isEqualTo(pend3);

        Map<String, Object> resumed = okMap("POST", "/api/ledgers/" + lid + "/plans/" + planId + "/resume", null, admin);
        assertThat(str(resumed.get("status"))).isEqualTo("active");
        List<Map<String, Object>> activePend = okList("GET", "/api/ledgers/" + lid + "/pendings?planId=" + planId, null, admin);
        assertThat(activePend).hasSize(1);
        assertThat(str(activePend.get(0).get("status"))).isEqualTo("pending");
        assertThat(num(activePend.get(0).get("periodNo"))).isEqualTo(3);

        Map<String, Object> ended = okMap("POST", "/api/ledgers/" + lid + "/plans/" + planId + "/end", null, admin);
        assertThat(str(ended.get("status"))).isEqualTo("ended");
        List<Map<String, Object>> noActive = okList("GET", "/api/ledgers/" + lid + "/pendings?planId=" + planId, null, admin);
        assertThat(noActive).isEmpty();

        // 计划/预算不写事件、审计页不可见
        Map<String, Object> eventsPage = okMap("GET", "/api/ledgers/" + lid + "/events?size=100", null, admin);
        for (Map<String, Object> ev : mapList(eventsPage.get("items"))) {
            String action = str(ev.get("action"));
            assertThat(action).as("计划/预算不应写 ledger_event").isNotIn(
                    "plan.create", "plan.update", "pending.confirm", "pending.skip", "budget.write");
        }

        // ---------- 8. 预算与预算对比（实际值始终现金流全额） ----------
        List<Map<String, Object>> budgets = okList("PUT", "/api/ledgers/" + lid + "/budgets",
                body("periodType", "month", "periodKey", monthKey, "items", List.of(
                        body("direction", "expense", "categoryId", null, "amount", 500000),
                        body("direction", "expense", "categoryId", meals, "amount", 100000),
                        body("direction", "income", "categoryId", null, "amount", 900000)
                )), admin);
        assertThat(budgets).hasSize(3);
        assertThat(okList("GET", "/api/ledgers/" + lid + "/budgets?periodType=month&periodKey=" + monthKey,
                null, admin)).hasSize(3);

        Map<String, Object> bva = okMap("GET", "/api/ledgers/" + lid + "/stats/budget-vs-actual?periodType=month&periodKey=" + monthKey,
                null, admin);
        Map<String, Object> mealsBudget = mapList(bva.get("items")).stream()
                .filter(i -> meals.equals(i.get("categoryId"))).findFirst().orElseThrow();
        assertThat(num(mealsBudget.get("actualAmount"))).isEqualTo(13000);
        assertThat(mealsBudget.get("exceeded")).isEqualTo(false);
        Map<String, Object> totalBudget = mapList(bva.get("items")).stream()
                .filter(i -> "expense".equals(i.get("direction")) && i.get("categoryId") == null).findFirst().orElseThrow();
        assertThat(num(totalBudget.get("actualAmount"))).isEqualTo(103000);

        // ---------- 9. 统计口径（现金流 vs 会计、退款抵减、投资亏损单列） ----------
        Map<String, Object> sumCash = okMap("GET", "/api/ledgers/" + lid + "/stats/summary?expenseBasis=cash", null, admin);
        assertThat(num(sumCash.get("income"))).isEqualTo(5000);
        assertThat(num(sumCash.get("expense"))).isEqualTo(103000);
        assertThat(num(sumCash.get("net"))).isEqualTo(-98000);
        assertThat(num(sumCash.get("expenseCash"))).isEqualTo(103000);
        assertThat(num(sumCash.get("expenseAccounting"))).isEqualTo(73000);
        assertThat(num(sumCash.get("refundTotal"))).isEqualTo(2000);
        assertThat(num(sumCash.get("principalPortion"))).isEqualTo(30000);
        assertThat(num(sumCash.get("interestPortion"))).isEqualTo(20000);
        assertThat(num(sumCash.get("investmentLoss"))).isEqualTo(10000);

        Map<String, Object> sumAcc = okMap("GET", "/api/ledgers/" + lid + "/stats/summary?expenseBasis=accounting", null, admin);
        assertThat(num(sumAcc.get("expense"))).isEqualTo(73000);
        assertThat(num(sumAcc.get("net"))).isEqualTo(-68000);

        Map<String, Object> byCat = okMap("GET", "/api/ledgers/" + lid + "/stats/by-category?direction=expense", null, admin);
        assertThat(num(byCat.get("total"))).isEqualTo(103000);
        Map<String, Object> mealsRow = mapList(byCat.get("items")).stream()
                .filter(i -> meals.equals(i.get("categoryId"))).findFirst().orElseThrow();
        assertThat(num(mealsRow.get("amount"))).isEqualTo(15000);
        assertThat(num(mealsRow.get("refundAmount"))).isEqualTo(2000);
        assertThat(num(mealsRow.get("netAmount"))).isEqualTo(13000);
        assertThat(mapList(byCat.get("items")).stream().anyMatch(i -> i.get("categoryId") == null && num(i.get("netAmount")) == 10000))
                .isTrue();

        Map<String, Object> home = okMap("GET", "/api/ledgers/" + lid + "/home?month=" + monthKey, null, admin);
        assertThat(num(home.get("income"))).isEqualTo(5000);
        assertThat(num(home.get("expense"))).isEqualTo(103000);
        assertThat(num(home.get("net"))).isEqualTo(-98000);
        Map<String, Object> prop = map(home.get("property"));
        assertThat(num(prop.get("activeTotal"))).isEqualTo(802000);
        assertThat(num(prop.get("illiquidTotal"))).isEqualTo(0);
        assertThat(num(prop.get("liabilityTotal"))).isEqualTo(1070000);
        assertThat(num(prop.get("netWorth"))).isEqualTo(-268000);
        assertThat(num(home.get("pendingCount"))).isZero();

        Map<String, Object> propStats = okMap("GET", "/api/ledgers/" + lid + "/stats/property", null, admin);
        assertThat(num(propStats.get("activeTotal"))).isEqualTo(802000);
        assertThat(num(propStats.get("netWorth"))).isEqualTo(-268000);

        // ---------- 10. 链完整性校验 ----------
        Map<String, Object> verify = okMap("POST", "/api/ledgers/" + lid + "/audit/verify", body("fromSeq", 1), admin);
        assertThat(verify.get("ok")).isEqualTo(true);
        assertThat(verify.get("firstBrokenSeq")).isNull();
        assertThat(num(verify.get("headSeq"))).isEqualTo(num(verify.get("totalRecords")));
        assertThat(num(verify.get("headSeq"))).isGreaterThanOrEqualTo(15);

        // ---------- 11. 普通用户：注册邀请 → 账本邀请（审计者只读）→ 归档只读 ----------
        Map<String, Object> silentForInvite = okMap("POST", "/api/auth/login/silent",
                body("code", "dev:flow-user-1"), null);
        assertThat(silentForInvite.get("needInvite")).isEqualTo(true);
        String inviteTicket = str(silentForInvite.get("ticket"));
        assertThat(inviteTicket).isNotBlank();
        Map<String, Object> regInvite = okMap("POST", "/api/admin/registration-invites",
                body("channel", "code", "targetValue", null, "ttlHours", 24, "maxUses", 1), admin);
        String inviteCode = str(regInvite.get("code"));
        assertThat(inviteCode).hasSize(8);
        Map<String, Object> redeemed = okMap("POST", "/api/auth/invite/redeem",
                body("code", inviteCode, "ticket", inviteTicket), null);
        String userToken = str(redeemed.get("token"));
        String username2 = str(map(redeemed.get("me")).get("username"));
        assertThat(username2).isNotBlank();

        Map<String, Object> ledgerInvite = okMap("POST", "/api/ledgers/" + lid + "/invites",
                body("inviteeType", "username", "inviteeValue", username2,
                        "presetRoleCode", "auditor", "ttlHours", 24), admin);
        String inviteId = str(ledgerInvite.get("id"));
        List<Map<String, Object>> myInvites = okList("GET", "/api/me/ledger-invites", null, userToken);
        assertThat(myInvites).anyMatch(i -> inviteId.equals(i.get("id")));
        Map<String, Object> accepted = okMap("POST", "/api/me/ledger-invites/" + inviteId + "/accept", null, userToken);
        assertThat(str(map(accepted.get("member")).get("roleCode"))).isEqualTo("auditor");

        // 审计者可读明细，但写 → 403/3006
        okMap("GET", "/api/ledgers/" + lid + "/records", null, userToken);
        fail("POST", "/api/ledgers/" + lid + "/records",
                body("businessType", "expense", "amount", 100, "businessDate", today,
                        "categoryId", meals, "fromAccountId", acctBank), userToken, 403, 3006);

        // 归档后写操作 → 403/3008
        Map<String, Object> archived = okMap("POST", "/api/ledgers/" + lid + "/archive", null, admin);
        assertThat(str(archived.get("status"))).isEqualTo("archived");
        fail("POST", "/api/ledgers/" + lid + "/records",
                body("businessType", "expense", "amount", 100, "businessDate", today,
                        "categoryId", meals, "fromAccountId", acctBank), admin, 403, 3008);

        // ---------- 12. 管理端概览 / 配置 / 角色模板 / 系统日志 ----------
        Map<String, Object> overview = okMap("GET", "/api/admin/overview", null, admin);
        assertThat(num(overview.get("userCount"))).isGreaterThanOrEqualTo(2);
        assertThat(num(overview.get("ledgerCount"))).isGreaterThanOrEqualTo(2);
        assertThat(num(overview.get("todaySmsCount"))).isGreaterThanOrEqualTo(0);
        assertThat(num(overview.get("usableInviteCount"))).isGreaterThanOrEqualTo(0);
        List<Map<String, Object>> cfg = okList("GET", "/api/admin/config", null, admin);
        assertThat(cfg).anyMatch(c -> "sms_interval_seconds".equals(c.get("key")));
        Map<String, Object> channelsCfg = cfg.stream().filter(c -> "registration_invite_channels".equals(c.get("key")))
                .findFirst().orElseThrow();
        assertThat(str(channelsCfg.get("value"))).contains("phone");
        Map<String, Object> updated = okMap("PUT", "/api/admin/config/sms_daily_per_phone",
                body("value", "6"), admin);
        assertThat(str(updated.get("value"))).isEqualTo("6");
        Map<String, Object> roleTpl = okMap("GET", "/api/admin/ledger-role-templates", null, admin);
        assertThat(mapList(roleTpl.get("roles"))).hasSize(2);
        // 改角色会记一条前后值是数组的日志（before/after 既可能是对象也可能是数组，解析不能只认对象）
        Map<String, Object> userList = okMap("GET", "/api/admin/users?size=100", null, admin);
        Map<String, Object> targets = mapList(userList.get("items")).stream()
                .filter(u -> username2.equals(u.get("username"))).findFirst().orElseThrow();
        okMap("PUT", "/api/admin/users/" + targets.get("id") + "/roles",
                body("roleCodes", List.of("ROLE_ADMIN", "ROLE_NORMAL")), admin);
        Map<String, Object> logs = okMap("GET", "/api/admin/admin-logs?size=100", null, admin);
        assertThat(mapList(logs.get("items")).stream().anyMatch(l -> "config.write".equals(l.get("action")))).isTrue();
        assertThat(mapList(logs.get("items")).stream().anyMatch(l -> "user.role.update".equals(l.get("action"))
                && l.get("before") instanceof List && l.get("after") instanceof List)).isTrue();
    }
}
