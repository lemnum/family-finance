package io.github.lemnum.finance;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** HP+异常验收：类别 / 标签 / 账户 / 资产 / 负债 的增删改查与校验边界（master.md）。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class MasterCrudApiTests extends ApiTestSupport {

    private final String today = LocalDate.now().toString();

    @Test
    void tagCrudOverHttp() {
        AdminSession admin = createAdmin("mastertagadm");
        String token = admin.token();
        String lid = createLedger(token, "标签验收之家", null);

        List<Map<String, Object>> tags = okList("GET", "/api/ledgers/" + lid + "/tags", null, token);
        assertThat(tags).isEmpty();

        Map<String, Object> created = okMap("POST", "/api/ledgers/" + lid + "/tags",
                body("name", "加班", "color", "#3366FF"), token);
        String tagId = str(created.get("id"));
        assertThat(tagId).isNotBlank();
        assertThat(str(created.get("name"))).isEqualTo("加班");
        assertThat(str(created.get("color"))).isEqualTo("#3366FF");

        fail("POST", "/api/ledgers/" + lid + "/tags", body("name", "加班"), token, 409, 5002);
        fail("POST", "/api/ledgers/" + lid + "/tags", body("name", "x".repeat(25)), token, 400, 1004);
        fail("POST", "/api/ledgers/" + lid + "/tags", body(), token, 400, 1001);

        Map<String, Object> second = okMap("POST", "/api/ledgers/" + lid + "/tags",
                body("name", "出差", "color", "#00AA88"), token);
        String secondId = str(second.get("id"));

        Map<String, Object> renamed = okMap("PATCH", "/api/ledgers/" + lid + "/tags/" + tagId,
                body("name", "加班费", "color", "#00AA88"), token);
        assertThat(str(renamed.get("name"))).isEqualTo("加班费");
        assertThat(str(renamed.get("color"))).isEqualTo("#00AA88");
        // 改名撞另一个有效标签
        fail("PATCH", "/api/ledgers/" + lid + "/tags/" + tagId, body("name", "出差"), token, 409, 5002);
        fail("PATCH", "/api/ledgers/" + lid + "/tags/" + tagId, body(), token, 400, 1001);
        fail("PATCH", "/api/ledgers/" + lid + "/tags/NOPE", body("name", "无"), token, 404, 4006);

        List<Map<String, Object>> afterCreate = okList("GET", "/api/ledgers/" + lid + "/tags", null, token);
        assertThat(afterCreate).extracting(t -> str(t.get("id"))).containsExactly(tagId, secondId);

        okEmpty("DELETE", "/api/ledgers/" + lid + "/tags/" + tagId, null, token);
        fail("DELETE", "/api/ledgers/" + lid + "/tags/" + tagId, null, token, 404, 4006);
        List<Map<String, Object>> afterDelete = okList("GET", "/api/ledgers/" + lid + "/tags", null, token);
        assertThat(afterDelete).extracting(t -> str(t.get("id"))).containsExactly(secondId);

        // 删除后可重建同名标签
        Map<String, Object> recreated = okMap("POST", "/api/ledgers/" + lid + "/tags", body("name", "加班"), token);
        assertThat(str(recreated.get("id"))).isNotEqualTo(tagId);
    }

    @Test
    void categoryCrudAndValidation() {
        AdminSession admin = createAdmin("mastercatadm");
        String token = admin.token();
        String lid = createLedger(token, "类别验收之家", null);

        fail("GET", "/api/category-templates/not_exist", null, token, 404, 4011);

        Map<String, Object> root = okMap("POST", "/api/ledgers/" + lid + "/categories",
                body("direction", "expense", "parentId", null, "name", "外卖", "color", "#FF8800", "sortOrder", 10), token);
        String rootId = str(root.get("id"));
        assertThat(str(root.get("direction"))).isEqualTo("expense");
        assertThat(root.get("parentId")).isNull();
        assertThat(str(root.get("status"))).isEqualTo("active");

        fail("POST", "/api/ledgers/" + lid + "/categories",
                body("direction", "expense", "name", "外卖"), token, 409, 5002);
        fail("POST", "/api/ledgers/" + lid + "/categories",
                body("direction", "other", "name", "非法方向"), token, 400, 1005);
        fail("POST", "/api/ledgers/" + lid + "/categories",
                body("direction", "expense", "name", "x".repeat(33)), token, 400, 1004);

        Map<String, Object> child = okMap("POST", "/api/ledgers/" + lid + "/categories",
                body("direction", "expense", "parentId", rootId, "name", "美团", "sortOrder", 1), token);
        String childId = str(child.get("id"));
        assertThat(str(child.get("parentId"))).isEqualTo(rootId);

        Map<String, Object> grand = okMap("POST", "/api/ledgers/" + lid + "/categories",
                body("direction", "expense", "parentId", childId, "name", "午餐外卖", "sortOrder", 1), token);
        String grandId = str(grand.get("id"));
        fail("POST", "/api/ledgers/" + lid + "/categories",
                body("direction", "expense", "parentId", grandId, "name", "第四级", "sortOrder", 1), token, 400, 1012);

        // 父级方向不一致 / 父级不存在
        fail("POST", "/api/ledgers/" + lid + "/categories",
                body("direction", "income", "parentId", rootId, "name", "工资"), token, 400, 1012);
        fail("POST", "/api/ledgers/" + lid + "/categories",
                body("direction", "expense", "parentId", "NOPE", "name", "悬空"), token, 400, 1006);

        Map<String, Object> incomeRoot = okMap("POST", "/api/ledgers/" + lid + "/categories",
                body("direction", "income", "parentId", null, "name", "工资", "color", "#00AA88", "sortOrder", 1), token);
        assertThat(str(incomeRoot.get("direction"))).isEqualTo("income");

        // 重命名 / 改色 / 排序 / 停用
        Map<String, Object> patched = okMap("PATCH", "/api/ledgers/" + lid + "/categories/" + rootId,
                body("name", "外卖餐", "color", "#00AA88", "sortOrder", 20, "status", "disabled"), token);
        assertThat(str(patched.get("name"))).isEqualTo("外卖餐");
        assertThat(str(patched.get("status"))).isEqualTo("disabled");
        assertThat(num(patched.get("sortOrder"))).isEqualTo(20);

        fail("PATCH", "/api/ledgers/" + lid + "/categories/" + rootId,
                body("direction", "income"), token, 400, 1019);
        fail("PATCH", "/api/ledgers/" + lid + "/categories/" + rootId, body(), token, 400, 1001);
        fail("PATCH", "/api/ledgers/" + lid + "/categories/NOPE", body("name", "无"), token, 404, 4006);

        // 停用后新流水不可选
        Map<String, Object> acctRes = okMap("POST", "/api/ledgers/" + lid + "/accounts",
                body("name", "现金", "type", "cash", "openingAmount", 100000, "openingDate", today), token);
        String acct = str(map(acctRes.get("account")).get("id"));
        fail("POST", "/api/ledgers/" + lid + "/records",
                body("businessType", "expense", "amount", 100, "businessDate", today,
                        "categoryId", rootId, "fromAccountId", acct), token, 400, 1006);

        // 停用节点挂载子节点：新挂子节点父级须 active
        fail("POST", "/api/ledgers/" + lid + "/categories",
                body("direction", "expense", "parentId", rootId, "name", "挂停用父", "sortOrder", 2), token, 400, 1006);

        // 默认树不含停用；includeDisabled=true 含
        Map<String, Object> tree = okMap("GET", "/api/ledgers/" + lid + "/categories", null, token);
        assertThat(findNode(mapList(tree.get("expense")), "外卖餐")).isNull();
        assertThat(findNode(mapList(tree.get("income")), "工资")).isNotNull();
        Map<String, Object> treeAll = okMap("GET", "/api/ledgers/" + lid + "/categories?includeDisabled=true", null, token);
        Map<String, Object> disabledNode = findNode(mapList(treeAll.get("expense")), "外卖餐");
        assertThat(disabledNode).isNotNull();
        assertThat(mapList(disabledNode.get("children"))).isNotEmpty();

        // 重新启用
        Map<String, Object> reEnabled = okMap("PATCH", "/api/ledgers/" + lid + "/categories/" + rootId,
                body("status", "active"), token);
        assertThat(str(reEnabled.get("status"))).isEqualTo("active");
        assertThat(findNode(mapList(okMap("GET", "/api/ledgers/" + lid + "/categories", null, token).get("expense")), "外卖餐"))
                .isNotNull();
    }

    @Test
    void accountCrudAndOpening() {
        AdminSession admin = createAdmin("masteracctadm");
        String token = admin.token();
        String lid = createLedger(token, "账户验收之家", null);
        String base = "/api/ledgers/" + lid + "/accounts";

        // 无期初建户
        Map<String, Object> created = okMap("POST", base,
                body("name", "现金钱包", "type", "cash", "tailNo", "1234", "remark", "日常零钱"), token);
        Map<String, Object> account = map(created.get("account"));
        String acctId = str(account.get("id"));
        String incCat = str(okMap("POST", "/api/ledgers/" + lid + "/categories",
                body("direction", "income", "parentId", null, "name", "工资", "sortOrder", 1), token).get("id"));
        assertThat(created.get("openingRecord")).isNull();
        assertThat(num(account.get("balance"))).isZero();
        assertThat(account.get("hasOpening")).isEqualTo(false);
        assertThat(str(account.get("currency"))).isEqualTo("CNY");

        fail("POST", base, body("name", "坏账户", "type", "cash", "tailNo", "12a4"), token, 400, 1017);
        fail("POST", base, body("name", "坏账户", "type", "bank", "creditLimit", 100000), token, 400, 1001);
        fail("POST", base, body("name", "坏账户", "type", "bank", "currency", "USD"), token, 400, 1001);
        fail("POST", base, body("name", "x".repeat(33), "type", "bank"), token, 400, 1004);

        Map<String, Object> got = okMap("GET", base + "/" + acctId, null, token);
        assertThat(str(got.get("name"))).isEqualTo("现金钱包");
        assertThat(str(got.get("tailNo"))).isEqualTo("1234");

        // 首次补录期初（负值）
        Map<String, Object> openingRes = okMap("POST", base + "/" + acctId + "/opening",
                body("amount", -50000, "businessDate", today), token);
        assertThat(str(map(openingRes.get("record")).get("businessType"))).isEqualTo("opening");
        assertThat(num(map(openingRes.get("account")).get("balance"))).isEqualTo(-50000);
        assertThat(map(openingRes.get("account")).get("hasOpening")).isEqualTo(true);
        // 每账户最多一笔期初
        fail("POST", base + "/" + acctId + "/opening", body("amount", 10000), token, 409, 5007);
        fail("POST", base + "/" + acctId + "/opening", body("amount", 0), token, 400, 1002);

        // PATCH 各类字段与不可变字段
        Map<String, Object> patched = okMap("PATCH", base + "/" + acctId,
                body("name", "零钱钱包", "tailNo", "5678", "remark", "改备注", "status", "disabled"), token);
        assertThat(str(patched.get("name"))).isEqualTo("零钱钱包");
        assertThat(str(patched.get("status"))).isEqualTo("disabled");
        fail("PATCH", base + "/" + acctId, body("type", "bank"), token, 400, 1019);
        fail("PATCH", base + "/" + acctId, body("currency", "USD"), token, 400, 1019);
        fail("PATCH", base + "/" + acctId, body("creditLimit", 10000), token, 400, 1001);
        fail("PATCH", base + "/" + acctId, body("status", "deleted"), token, 400, 1005);
        fail("PATCH", base + "/NOPE", body("name", "无"), token, 404, 4003);

        // 停用态可见于 status=disabled；余额非 0 不可删
        List<Map<String, Object>> disabledList = okList("GET", base + "?status=disabled", null, token);
        assertThat(disabledList).extracting(a -> str(a.get("id"))).contains(acctId);
        fail("DELETE", base + "/" + acctId, null, token, 409, 5006);

        // 解禁后补一笔收入到 0，再删除
        okMap("PATCH", base + "/" + acctId, body("status", "active"), token);
        okMap("POST", "/api/ledgers/" + lid + "/records",
                body("businessType", "income", "amount", 50000, "businessDate", today,
                        "categoryId", incCat, "toAccountId", acctId), token);

        okEmpty("DELETE", base + "/" + acctId, null, token);
        fail("GET", base + "/" + acctId, null, token, 404, 4003);
        fail("DELETE", base + "/" + acctId, null, token, 404, 4003);
        fail("PATCH", base + "/" + acctId, body("name", "已删"), token, 404, 4003);
        fail("POST", base + "/" + acctId + "/opening", body("amount", 100), token, 404, 4003);

        List<Map<String, Object>> defaultList = okList("GET", base, null, token);
        assertThat(defaultList).extracting(a -> str(a.get("id"))).doesNotContain(acctId);
        List<Map<String, Object>> allList = okList("GET", base + "?status=all", null, token);
        assertThat(allList).extracting(a -> str(a.get("id"))).contains(acctId);

        // 信用卡额度
        Map<String, Object> card = okMap("POST", base,
                body("name", "信用卡", "type", "credit_card", "creditLimit", 5000000,
                        "openingAmount", -200000, "openingDate", today), token);
        assertThat(num(map(card.get("account")).get("creditLimit"))).isEqualTo(5000000);
        assertThat(num(map(card.get("account")).get("balance"))).isEqualTo(-200000);
    }

    @Test
    void assetAndLiabilityReadWrite() {
        AdminSession admin = createAdmin("masterassadm");
        String token = admin.token();
        String lid = createLedger(token, "资产验收之家", null);
        String base = "/api/ledgers/" + lid;

        String acct = str(map(okMap("POST", base + "/accounts",
                body("name", "储蓄卡", "type", "bank", "openingAmount", 1000000, "openingDate", today), token)
                .get("account")).get("id"));

        // ---- 资产 ----
        Map<String, Object> assetRes = okMap("POST", base + "/assets",
                body("name", "稳健理财", "assetType", "wealth", "costAmount", 100000,
                        "totalUnits", 100, "unitLabel", "份", "startDate", "2026-01-01",
                        "endDate", "2027-01-01", "expectedReturn", 5000, "accountId", acct,
                        "businessDate", today), token);
        String assetId = str(map(assetRes.get("asset")).get("id"));
        assertThat(str(map(assetRes.get("record")).get("businessType"))).isEqualTo("transfer");
        assertThat(str(map(assetRes.get("asset")).get("status"))).isEqualTo("holding");

        fail("POST", base + "/assets", body("name", "无账户资产", "assetType", "wealth",
                "costAmount", 100000, "totalUnits", 100, "businessDate", today), token, 400, 1020);
        fail("POST", base + "/assets", body("name", "零成本", "assetType", "wealth",
                "costAmount", 0, "totalUnits", 100, "accountId", acct), token, 400, 1002);
        fail("POST", base + "/assets", body("name", "零份额", "assetType", "wealth",
                "costAmount", 100, "totalUnits", 0, "accountId", acct), token, 400, 1011);

        List<Map<String, Object>> assets = okList("GET", base + "/assets?status=holding&assetType=wealth", null, token);
        assertThat(assets).extracting(a -> str(a.get("id"))).contains(assetId);
        assertThat(okList("GET", base + "/assets?assetType=stock", null, token)).isEmpty();

        Map<String, Object> assetGot = okMap("GET", base + "/assets/" + assetId, null, token);
        assertThat(num(assetGot.get("remainingCost"))).isEqualTo(100000);
        assertThat(num(assetGot.get("remainingUnits"))).isEqualTo(100);
        fail("GET", base + "/assets/NOPE", null, token, 404, 4004);

        Map<String, Object> assetPatched = okMap("PATCH", base + "/assets/" + assetId,
                body("name", "稳健理财A", "excludeFromNetWorth", true, "remark", "养老钱"), token);
        assertThat(str(assetPatched.get("name"))).isEqualTo("稳健理财A");
        assertThat(assetPatched.get("excludeFromNetWorth")).isEqualTo(true);
        fail("PATCH", base + "/assets/" + assetId, body("costAmount", 200000), token, 400, 1019);
        fail("PATCH", base + "/assets/" + assetId, body("totalUnits", 200), token, 400, 1019);
        fail("PATCH", base + "/assets/" + assetId, body("accountId", "other"), token, 400, 1019);
        fail("PATCH", base + "/assets/NOPE", body("name", "无"), token, 404, 4004);

        // 状态机：holding → matured → holding 禁止；未清零不能 sold
        fail("PATCH", base + "/assets/" + assetId, body("status", "sold"), token, 409, 5008);
        Map<String, Object> matured = okMap("PATCH", base + "/assets/" + assetId, body("status", "matured"), token);
        assertThat(str(matured.get("status"))).isEqualTo("matured");
        fail("PATCH", base + "/assets/" + assetId, body("status", "holding"), token, 409, 5008);
        fail("POST", base + "/assets/" + assetId + "/extract",
                body("units", 10, "receivedAmount", 12000, "businessDate", today), token, 409, 5008);

        // 提取校验
        Map<String, Object> asset2Res = okMap("POST", base + "/assets",
                body("name", "股票账户", "assetType", "stock", "costAmount", 50000,
                        "totalUnits", 50, "accountId", acct, "businessDate", today), token);
        String asset2 = str(map(asset2Res.get("asset")).get("id"));
        fail("POST", base + "/assets/" + asset2 + "/extract",
                body("units", 60, "receivedAmount", 10000, "businessDate", today), token, 400, 1011);
        fail("POST", base + "/assets/" + asset2 + "/extract",
                body("units", 10, "receivedAmount", -1, "businessDate", today), token, 400, 1002);
        fail("POST", base + "/assets/NOPE/extract",
                body("units", 10, "receivedAmount", 100, "businessDate", today), token, 404, 4004);

        // ---- 负债 ----
        Map<String, Object> liabRes = okMap("POST", base + "/liabilities",
                body("name", "房贷", "liabilityType", "mortgage", "principal", 1000000,
                        "mode", "opening", "startDate", "2025-01-01", "endDate", "2055-01-01",
                        "businessDate", today, "remark", "商贷"), token);
        String liabId = str(map(liabRes.get("liability")).get("id"));
        assertThat(str(map(liabRes.get("record")).get("businessType"))).isEqualTo("opening");
        assertThat(num(map(liabRes.get("liability")).get("remainingPrincipal"))).isEqualTo(1000000);

        fail("POST", base + "/liabilities", body("name", "零本金", "liabilityType", "other",
                "principal", 0, "mode", "opening", "businessDate", today), token, 400, 1002);
        fail("POST", base + "/liabilities", body("name", "坏模式", "liabilityType", "other",
                "principal", 100, "mode", "weird", "businessDate", today), token, 400, 1005);
        fail("POST", base + "/liabilities", body("name", "借入无账户", "liabilityType", "other",
                "principal", 100, "mode", "borrow", "businessDate", today), token, 400, 1020);

        List<Map<String, Object>> liabs = okList("GET", base + "/liabilities?status=active", null, token);
        assertThat(liabs).extracting(l -> str(l.get("id"))).contains(liabId);
        assertThat(okList("GET", base + "/liabilities?status=settled", null, token)).isEmpty();

        Map<String, Object> liabGot = okMap("GET", base + "/liabilities/" + liabId, null, token);
        assertThat(str(liabGot.get("name"))).isEqualTo("房贷");
        fail("GET", base + "/liabilities/NOPE", null, token, 404, 4005);

        Map<String, Object> liabPatched = okMap("PATCH", base + "/liabilities/" + liabId,
                body("name", "房贷（商贷）", "remark", "利率调整"), token);
        assertThat(str(liabPatched.get("name"))).isEqualTo("房贷（商贷）");
        fail("PATCH", base + "/liabilities/" + liabId, body("principal", 2000000), token, 400, 1019);
        fail("PATCH", base + "/liabilities/" + liabId, body("initialPrincipal", 2000000), token, 400, 1019);
        fail("PATCH", base + "/liabilities/" + liabId, body("status", "settled"), token, 400, 1019);
        fail("PATCH", base + "/liabilities/NOPE", body("name", "无"), token, 404, 4005);

        // 财产视图（完整口径：期初 100 万现金 - 15 万资产买入应在账户里扣，房贷 100 万）
        Map<String, Object> prop = okMap("GET", base + "/stats/property", null, token);
        assertThat(num(prop.get("activeTotal"))).isEqualTo(850000);
        assertThat(num(prop.get("illiquidTotal"))).isEqualTo(150000);
        assertThat(num(prop.get("liabilityTotal"))).isEqualTo(1000000);
        assertThat(num(prop.get("netWorth"))).isZero();
    }
}
