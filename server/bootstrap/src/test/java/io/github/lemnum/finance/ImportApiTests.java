package io.github.lemnum.finance;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lemnum.finance.application.domain.JsonUtil;
import java.io.ByteArrayOutputStream;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** 账单导入（docs/api/import.md）端到端验收：预览、规则、提交入账、去重、跨账本、错误路径。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ImportApiTests extends ApiTestSupport {

    private final String today = LocalDate.now().toString();

    private Resp multipartPreview(String token, String ledgerId, String source, String password, String fileName,
                                  byte[] content) {
        try {
            String boundary = "----importtest" + System.nanoTime();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            writeField(out, boundary, "source", source);
            if (password != null) writeField(out, boundary, "password", password);
            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write("Content-Type: application/octet-stream\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            out.write(content);
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));
            out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

            HttpRequest req = HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + port + "/api/ledgers/" + ledgerId + "/imports/preview"))
                    .timeout(java.time.Duration.ofSeconds(30))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .header("Authorization", "Bearer " + token)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()))
                    .build();
            HttpResponse<String> resp = HttpClient.newHttpClient().send(req,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            Map<String, Object> root = JsonUtil.parseMap(resp.body());
            assertThat(root).as(resp.body()).isNotNull();
            return new Resp(resp.statusCode(), ((Number) root.get("code")).intValue(),
                    String.valueOf(root.get("message")), root.get("data"));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void writeField(ByteArrayOutputStream out, String boundary, String name, String value)
            throws Exception {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private String createAccount(String token, String ledgerId, String name, String type, String tailNo) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("type", type);
        if (tailNo != null) body.put("tailNo", tailNo);
        body.put("currency", "CNY");
        Map<String, Object> created = okMap("POST", "/api/ledgers/" + ledgerId + "/accounts", body, token);
        return str(map(created.get("account")).get("id"));
    }

    private String createCategory(String token, String ledgerId, String direction, String parentId, String name) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("direction", direction);
        body.put("parentId", parentId);
        body.put("name", name);
        body.put("sortOrder", 10);
        return str(okMap("POST", "/api/ledgers/" + ledgerId + "/categories", body, token).get("id"));
    }

    private static byte[] wechatCsv(String... rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("微信支付账单明细\n");
        sb.append("微信昵称：[测试]\n");
        sb.append("起止时间：[2026-12-01 00:00:00] 至 [2026-12-31 23:59:59]\n");
        sb.append("----------------------微信支付账单明细列表--------------------\n");
        sb.append("交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注\n");
        for (String r : rows) sb.append(r).append('\n');
        sb.append("----------------------共").append(rows.length).append("笔记录----------------------\n");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, Object> itemByKey(List<Map<String, Object>> items, String externalNoFragment) {
        return items.stream().filter(i -> {
            String no = str(i.get("externalNo"));
            return no != null && no.equals(externalNoFragment);
        }).findFirst().orElseThrow(() -> new AssertionError("未找到账单行 " + externalNoFragment));
    }

    @Test
    void wechatPreviewCommitAndDedupe() {
        AdminSession admin = createAdmin("importadm1");
        String token = admin.token();
        String lid = createLedger(token, "导入验收之家", null);

        String accChange = createAccount(token, lid, "零钱", "third_party", null);
        String accBank = createAccount(token, lid, "招商银行", "bank", "1234");
        String accLqt = createAccount(token, lid, "零钱通", "third_party", null);
        String catRoot = createCategory(token, lid, "expense", null, "餐饮");
        String catWaimai = createCategory(token, lid, "expense", catRoot, "外卖");
        String catSalary = createCategory(token, lid, "income", null, "其他收入");

        // 映射规则：关键词「美团」→ 外卖；支付方式「招商银行(1234)」→ 招商银行 & 归属人=公共
        Map<String, Object> ruleCat = okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "category", "matchField", "keyword", "matchKey", "美团", "targetId", catWaimai), token);
        assertThat(str(ruleCat.get("targetName"))).isEqualTo("外卖");
        okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "account", "matchField", "pay_method", "matchKey", "招商银行(1234)", "targetId", accBank), token);
        okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "owner", "matchField", "pay_method", "matchKey", "招商银行(1234)", "targetId", null), token);
        okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "category", "matchField", "keyword", "matchKey", "转账", "targetId", catSalary), token);

        byte[] csv = wechatCsv(
                today + " 12:30:45,商户消费,美团,订单A,支出,¥38.50,零钱,支付成功,4200001,M001,/",
                today + " 08:00:00,转账,张三,转账,收入,¥200.00,零钱,已收钱,4200002,M002,",
                today + " 09:10:00,零钱通,零钱通,转入零钱通,不计收支,¥1000.00,招商银行(1234),支付成功,4200003,M003,",
                today + " 10:00:00,商户消费,滴滴出行,滴滴打车,支出,¥25.00,花呗(9999),支付成功,4200004,M004,",
                "2020-01-01 10:00:00,商户消费,美团,旧账单,支出,¥10.00,零钱,支付成功,4200005,M005,");

        Resp pv = multipartPreview(token, lid, "wechat", null, "bill.csv", csv);
        assertThat(pv.status()).as(pv.message()).isEqualTo(200);
        Map<String, Object> data = map(pv.data());
        assertThat(str(data.get("entryLedgerId"))).isEqualTo(lid);
        Map<String, Object> stats = map(data.get("stats"));
        assertThat(num(stats.get("total"))).isEqualTo(5);
        assertThat(num(stats.get("included"))).isEqualTo(3);
        assertThat(num(stats.get("blocked"))).isEqualTo(2);

        List<Map<String, Object>> items = mapList(data.get("items"));
        assertThat(items).hasSize(5);

        Map<String, Object> r1 = itemByKey(items, "4200001");
        assertThat(str(r1.get("action"))).isEqualTo("expense");
        assertThat(num(r1.get("amount"))).isEqualTo(3850);
        assertThat(str(r1.get("categoryId"))).isEqualTo(catWaimai); // 来自关键词规则
        assertThat(str(r1.get("fromAccountId"))).isEqualTo(accChange); // 名称精确匹配
        assertThat(str(r1.get("ownerUserId"))).isEqualTo(admin.userId());
        assertThat(r1.get("included")).isEqualTo(true);
        assertThat(values(r1.get("issues"))).isEmpty();

        Map<String, Object> r2 = itemByKey(items, "4200002");
        assertThat(str(r2.get("action"))).isEqualTo("income");
        assertThat(str(r2.get("categoryId"))).isEqualTo(catSalary);
        assertThat(str(r2.get("toAccountId"))).isEqualTo(accChange);
        assertThat(r2.get("included")).isEqualTo(true);

        Map<String, Object> r3 = itemByKey(items, "4200003");
        assertThat(str(r3.get("action"))).isEqualTo("transfer");
        assertThat(str(r3.get("fromAccountId"))).isEqualTo(accBank); // 来自规则 + 尾号
        assertThat(str(r3.get("toAccountId"))).isEqualTo(accLqt); // 名称出现在账单文本
        assertThat(r3.get("ownerUserId")).isNull(); // 归属规则=公共
        assertThat(r3.get("included")).isEqualTo(true);

        Map<String, Object> r4 = itemByKey(items, "4200004");
        assertThat(str(r4.get("action"))).isEqualTo("expense");
        assertThat(values(r4.get("issues"))).contains("fromAccount", "category");
        assertThat(r4.get("included")).isEqualTo(false);

        Map<String, Object> r5 = itemByKey(items, "4200005");
        assertThat(values(r5.get("issues"))).contains("beforeLedger");
        assertThat(r5.get("included")).isEqualTo(false);

        // 支付方式映射聚合
        List<Map<String, Object>> payMethods = mapList(data.get("payMethods"));
        assertThat(payMethods).extracting(m -> m.get("key")).contains("零钱", "招商银行(1234)", "花呗(9999)");

        // 提交：included 的入账，其余 skip
        List<Object> commitItems = new ArrayList<>();
        for (Map<String, Object> it : items) {
            Map<String, Object> ci = new LinkedHashMap<>();
            boolean inc = Boolean.TRUE.equals(it.get("included"));
            ci.put("ledgerId", lid);
            ci.put("externalKey", it.get("externalKey"));
            ci.put("externalNo", it.get("externalNo"));
            ci.put("action", inc ? it.get("action") : "skip");
            ci.put("date", it.get("date"));
            ci.put("amount", it.get("amount"));
            ci.put("categoryId", it.get("categoryId"));
            ci.put("fromAccountId", it.get("fromAccountId"));
            ci.put("toAccountId", it.get("toAccountId"));
            ci.put("ownerUserId", it.get("ownerUserId"));
            ci.put("remark", it.get("remark"));
            ci.put("refundOfKey", it.get("refundOfKey"));
            commitItems.add(ci);
        }
        Map<String, Object> commitBody = new LinkedHashMap<>();
        commitBody.put("source", "wechat");
        commitBody.put("fileName", "bill.csv");
        commitBody.put("items", commitItems);
        commitBody.put("remember", List.of(body("ledgerId", lid, "ruleType", "account", "matchField", "pay_method",
                "matchKey", "零钱", "targetId", accChange)));
        Map<String, Object> result = okMap("POST", "/api/ledgers/" + lid + "/imports", commitBody, token);
        assertThat(num(result.get("total"))).isEqualTo(5);
        assertThat(num(result.get("imported"))).isEqualTo(3);
        assertThat(num(result.get("skipped"))).isEqualTo(2);
        assertThat(num(result.get("duplicate"))).isEqualTo(0);

        // 流水已入账
        List<Map<String, Object>> recs = mapList(okMap("GET", "/api/ledgers/" + lid + "/records?size=50", null, token)
                .get("items"));
        assertThat(recs).hasSize(3);
        Map<String, Object> exp = recs.stream().filter(r -> "expense".equals(r.get("businessType"))).findFirst().orElseThrow();
        assertThat(num(exp.get("amount"))).isEqualTo(3850);
        assertThat(str(exp.get("categoryId"))).isEqualTo(catWaimai);
        assertThat(str(map(exp.get("fromAccount")).get("id"))).isEqualTo(accChange);
        Map<String, Object> tr = recs.stream().filter(r -> "transfer".equals(r.get("businessType"))).findFirst().orElseThrow();
        assertThat(str(tr.get("transferKind"))).isEqualTo("account_account");
        assertThat(str(map(tr.get("fromAccount")).get("id"))).isEqualTo(accBank);
        assertThat(str(map(tr.get("toAccount")).get("id"))).isEqualTo(accLqt);
        assertThat(tr.get("ownerUserId")).isNull();

        // 余额投影：零钱 -38.50 +200.00；招行 -1000；零钱通 +1000
        List<Map<String, Object>> accounts = okList("GET", "/api/ledgers/" + lid + "/accounts", null, token);
        assertThat(num(findByName(accounts, "零钱").get("balance"))).isEqualTo(16150);
        assertThat(num(findByName(accounts, "招商银行").get("balance"))).isEqualTo(-100000);
        assertThat(num(findByName(accounts, "零钱通").get("balance"))).isEqualTo(100000);

        // 再次预览同一文件：已入账 3 行标重复；上次忽略的 2 行标 prevSkipped
        Resp pv2 = multipartPreview(token, lid, "wechat", null, "bill.csv", csv);
        assertThat(pv2.status()).as(pv2.message()).isEqualTo(200);
        List<Map<String, Object>> items2 = mapList(map(pv2.data()).get("items"));
        assertThat(values(itemByKey(items2, "4200001").get("flags"))).contains("duplicate");
        assertThat(itemByKey(items2, "4200001").get("included")).isEqualTo(false);
        assertThat(values(itemByKey(items2, "4200004").get("flags"))).contains("prevSkipped");
        assertThat(num(map(map(pv2.data()).get("stats")).get("included"))).isEqualTo(0);

        // 再次提交（全 skip）：已入账的 3 行按重复计数，不再写流水
        List<Object> dupItems = new ArrayList<>();
        for (Map<String, Object> it : items2) {
            Map<String, Object> ci = new LinkedHashMap<>();
            ci.put("ledgerId", lid);
            ci.put("externalKey", it.get("externalKey"));
            ci.put("externalNo", it.get("externalNo"));
            ci.put("action", "skip");
            ci.put("date", it.get("date"));
            ci.put("amount", it.get("amount"));
            dupItems.add(ci);
        }
        Map<String, Object> res2 = okMap("POST", "/api/ledgers/" + lid + "/imports",
                body("source", "wechat", "items", dupItems), token);
        assertThat(num(res2.get("imported"))).isEqualTo(0);
        assertThat(num(res2.get("duplicate"))).isEqualTo(3);
        assertThat(num(res2.get("skipped"))).isEqualTo(2);
        List<Map<String, Object>> recs2 = mapList(okMap("GET", "/api/ledgers/" + lid + "/records?size=50", null, token)
                .get("items"));
        assertThat(recs2).hasSize(3);

        // remember 规则已保存
        List<Map<String, Object>> rules = okList("GET", "/api/ledgers/" + lid + "/import-rules", null, token);
        assertThat(rules).anySatisfy(r -> {
            assertThat(str(r.get("ruleType"))).isEqualTo("account");
            assertThat(str(r.get("matchKey"))).isEqualTo("零钱");
            assertThat(str(r.get("targetId"))).isEqualTo(accChange);
        });
    }

    @Test
    void crossLedgerCommitRulesCrudAndErrors() {
        AdminSession admin = createAdmin("importadm2");
        String token = admin.token();
        String lidA = createLedger(token, "导入A账本", null);
        String lidB = createLedger(token, "导入B账本", null);

        String accA = createAccount(token, lidA, "零钱", "third_party", null);
        String accB = createAccount(token, lidB, "现金", "cash", null);
        String catARoot = createCategory(token, lidA, "expense", null, "餐饮");
        String catA = createCategory(token, lidA, "expense", catARoot, "外卖");
        String catBRoot = createCategory(token, lidB, "expense", null, "餐饮");
        String catB = createCategory(token, lidB, "expense", catBRoot, "外卖");

        byte[] csv = wechatCsv(today + " 12:30:45,商户消费,美团,外卖订单,支出,¥38.50,零钱,支付成功,5200001,M101,");
        Resp pv = multipartPreview(token, lidA, "wechat", null, "bill.csv", csv);
        assertThat(pv.status()).as(pv.message()).isEqualTo(200);
        Map<String, Object> data = map(pv.data());
        List<Map<String, Object>> targets = mapList(data.get("targets"));
        assertThat(targets).extracting(t -> str(t.get("id"))).contains(lidA, lidB);
        Map<String, Object> item = mapList(data.get("items")).get(0);
        assertThat(item.get("included")).isEqualTo(true);
        assertThat(str(item.get("categoryId"))).isEqualTo(catA);

        // 改判到 B 账本（客户端同名重映射：类别→B 的外卖，账户→B 的现金）
        Map<String, Object> ci = new LinkedHashMap<>();
        ci.put("ledgerId", lidB);
        ci.put("externalKey", item.get("externalKey"));
        ci.put("externalNo", item.get("externalNo"));
        ci.put("action", "expense");
        ci.put("date", item.get("date"));
        ci.put("amount", item.get("amount"));
        ci.put("categoryId", catB);
        ci.put("fromAccountId", accB);
        ci.put("ownerUserId", admin.userId());
        ci.put("remark", item.get("remark"));
        Map<String, Object> res = okMap("POST", "/api/ledgers/" + lidA + "/imports",
                body("source", "wechat", "items", List.of(ci)), token);
        assertThat(num(res.get("imported"))).isEqualTo(1);
        assertThat(mapList(okMap("GET", "/api/ledgers/" + lidB + "/records", null, token).get("items"))).hasSize(1);
        assertThat(mapList(okMap("GET", "/api/ledgers/" + lidA + "/records", null, token).get("items"))).isEmpty();
        assertThat(num(findByName(okList("GET", "/api/ledgers/" + lidB + "/accounts", null, token), "现金").get("balance")))
                .isEqualTo(-3850);

        // 规则 CRUD
        assertThat(okList("GET", "/api/ledgers/" + lidA + "/import-rules", null, token)).isEmpty();
        Map<String, Object> rule = okMap("POST", "/api/ledgers/" + lidA + "/import-rules",
                body("ruleType", "account", "matchField", "pay_method", "matchKey", "零钱", "targetId", accA), token);
        String ruleId = str(rule.get("id"));
        assertThat(str(rule.get("targetName"))).isEqualTo("零钱");
        // 同键覆盖：不新增行
        okMap("POST", "/api/ledgers/" + lidA + "/import-rules",
                body("ruleType", "account", "matchField", "pay_method", "matchKey", "零钱", "targetId", accA), token);
        assertThat(okList("GET", "/api/ledgers/" + lidA + "/import-rules", null, token)).hasSize(1);
        // 校验
        fail("POST", "/api/ledgers/" + lidA + "/import-rules",
                body("ruleType", "account", "matchField", "keyword", "matchKey", "x", "targetId", accA), token, 400, 1005);
        fail("POST", "/api/ledgers/" + lidA + "/import-rules",
                body("ruleType", "account", "matchField", "pay_method", "matchKey", "x", "targetId", "NOPE"), token, 400, 1006);
        fail("POST", "/api/ledgers/" + lidA + "/import-rules",
                body("ruleType", "owner", "matchField", "pay_method", "matchKey", "x", "targetId", "not-member"), token, 400, 1006);
        okEmpty("DELETE", "/api/ledgers/" + lidA + "/import-rules/" + ruleId, null, token);
        fail("DELETE", "/api/ledgers/" + lidA + "/import-rules/" + ruleId, null, token, 404, 4006);

        // 错误路径
        Resp badSource = multipartPreview(token, lidA, "bank", null, "bill.csv", csv);
        assertThat(badSource.status()).isEqualTo(400);
        assertThat(badSource.code()).isEqualTo(1005);
        Resp noHeader = multipartPreview(token, lidA, "wechat", null, "bill.csv",
                "不是账单".getBytes(StandardCharsets.UTF_8));
        assertThat(noHeader.status()).isEqualTo(400);
        assertThat(noHeader.code()).isEqualTo(1032);
        // 缺少 file 字段
        Resp noFile = multipartPreview(token, lidA, "wechat", null, "bill.csv", new byte[0]);
        assertThat(noFile.status()).isEqualTo(400);
        assertThat(noFile.code()).isEqualTo(1001);
        fail("POST", "/api/ledgers/" + lidA + "/imports", body("source", "wechat"), token, 400, 1001);
        fail("POST", "/api/ledgers/" + lidA + "/imports", body("source", "bank", "items", List.of()), token, 400, 1005);

        // 提交校验错误带行号：未知目标账本 / 缺类别
        Map<String, Object> badLedger = new LinkedHashMap<>(ci);
        badLedger.put("externalKey", "no:9999999:o");
        badLedger.put("ledgerId", "NOPE_LEDGER");
        Resp r404 = call("POST", "/api/ledgers/" + lidA + "/imports",
                body("source", "wechat", "items", List.of(badLedger)), token, 404);
        assertThat(r404.message()).contains("第 1 行");

        Map<String, Object> noCat = new LinkedHashMap<>(ci);
        noCat.put("externalKey", "no:8888888:o");
        noCat.put("ledgerId", lidA);
        noCat.put("categoryId", null);
        noCat.put("fromAccountId", accA);
        Resp r400 = call("POST", "/api/ledgers/" + lidA + "/imports",
                body("source", "wechat", "items", List.of(noCat)), token, 400);
        assertThat(r400.code()).isEqualTo(1020);
        assertThat(r400.message()).contains("第 1 行");

        // 早于账本创建日：预览标 beforeLedger；强行提交被 1003 拒绝（整批回滚）
        byte[] oldCsv = wechatCsv("2020-01-01 10:00:00,商户消费,美团,外卖订单,支出,¥10.00,零钱,支付成功,6200001,M201,");
        Resp oldPv = multipartPreview(token, lidA, "wechat", null, "bill.csv", oldCsv);
        assertThat(oldPv.status()).as(oldPv.message()).isEqualTo(200);
        Map<String, Object> oldItem = mapList(map(oldPv.data()).get("items")).get(0);
        assertThat(values(oldItem.get("issues"))).contains("beforeLedger");
        assertThat(oldItem.get("included")).isEqualTo(false);
        Map<String, Object> oldCommit = new LinkedHashMap<>();
        oldCommit.put("ledgerId", lidA);
        oldCommit.put("externalKey", oldItem.get("externalKey"));
        oldCommit.put("action", "expense");
        oldCommit.put("date", "2020-01-01");
        oldCommit.put("amount", 1000);
        oldCommit.put("categoryId", catA);
        oldCommit.put("fromAccountId", accA);
        Resp oldResp = call("POST", "/api/ledgers/" + lidA + "/imports",
                body("source", "wechat", "items", List.of(oldCommit)), token, 400);
        assertThat(oldResp.code()).isEqualTo(1003);
        assertThat(oldResp.message()).contains("第 1 行");
        assertThat(mapList(okMap("GET", "/api/ledgers/" + lidA + "/records", null, token).get("items"))).isEmpty();
    }

    @Test
    void privateRulesScopedPerUserAndOverrideShared() {
        AdminSession admin = createAdmin("importadm3");
        String tokA = admin.token();
        String lid = createLedger(tokA, "规则作用域之家", null);
        String accChange = createAccount(tokA, lid, "零钱", "third_party", null);
        String accCash = createAccount(tokA, lid, "现金", "cash", null);
        String accMyCard = createAccount(tokA, lid, "我的储蓄卡", "bank", "5678");
        String catRoot = createCategory(tokA, lid, "expense", null, "餐饮");
        String catWaimai = createCategory(tokA, lid, "expense", catRoot, "外卖");
        String catTangs = createCategory(tokA, lid, "expense", catRoot, "堂食");

        // 第二个成员 B（维护者，有 record.write）
        Registered b = registerUser(tokA, "import-m3");
        Map<String, Object> inv = okMap("POST", "/api/ledgers/" + lid + "/invites",
                body("inviteeType", "username", "inviteeValue", b.username(), "presetRoleCode", "maintainer",
                        "ttlHours", 24), tokA);
        okMap("POST", "/api/me/ledger-invites/" + inv.get("id") + "/accept", null, b.token());
        String tokB = b.token();

        // 共享规则（缺省 scope=shared）：零钱 → 零钱账户；关键词「美团」→ 外卖
        Map<String, Object> sharedAcc = okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "account", "matchField", "pay_method", "matchKey", "零钱", "targetId", accChange), tokA);
        assertThat(str(sharedAcc.get("scope"))).isEqualTo("shared");
        okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "category", "matchField", "keyword", "matchKey", "美团", "targetId", catWaimai), tokA);

        // A 的私有规则：招商银行(5678) → 我的储蓄卡（仅 A 可见可命中）
        Map<String, Object> privA = okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "account", "matchField", "pay_method", "matchKey", "招商银行(5678)", "targetId", accMyCard,
                        "scope", "private"), tokA);
        assertThat(str(privA.get("scope"))).isEqualTo("private");
        String privAId = str(privA.get("id"));

        // B 的私有规则：与共享同键（零钱 / 美团），命中时覆盖共享；同键再次保存为覆盖不新增
        Map<String, Object> privBAcc = okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "account", "matchField", "pay_method", "matchKey", "零钱", "targetId", accCash,
                        "scope", "private"), tokB);
        assertThat(str(privBAcc.get("scope"))).isEqualTo("private");
        okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "account", "matchField", "pay_method", "matchKey", "零钱", "targetId", accCash,
                        "scope", "private"), tokB);
        okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "category", "matchField", "keyword", "matchKey", "美团", "targetId", catTangs,
                        "scope", "private"), tokB);

        // 列表可见性：A 只看到共享 2 + 自己私有 1；B 看到共享 2 + 自己私有 2
        List<Map<String, Object>> rulesA = okList("GET", "/api/ledgers/" + lid + "/import-rules", null, tokA);
        assertThat(rulesA).hasSize(3);
        assertThat(rulesA).noneMatch(r -> "招商银行(5678)".equals(r.get("matchKey")) && !privAId.equals(r.get("id")));
        assertThat(rulesA).noneMatch(r -> "零钱".equals(r.get("matchKey")) && "private".equals(r.get("scope")));
        List<Map<String, Object>> rulesB = okList("GET", "/api/ledgers/" + lid + "/import-rules", null, tokB);
        assertThat(rulesB).hasSize(4);
        assertThat(rulesB).noneMatch(r -> "招商银行(5678)".equals(r.get("matchKey")));
        assertThat(rulesB).anyMatch(r -> "零钱".equals(r.get("matchKey")) && "shared".equals(r.get("scope"))
                && accChange.equals(r.get("targetId")));
        assertThat(rulesB).anyMatch(r -> "零钱".equals(r.get("matchKey")) && "private".equals(r.get("scope"))
                && accCash.equals(r.get("targetId")));

        // 同一账单：A 预览命中共享规则；B 预览私有规则覆盖共享规则
        byte[] csv = wechatCsv(today + " 12:30:45,商户消费,美团,订单A,支出,¥38.50,零钱,支付成功,7200001,M301,");
        Resp pvA = multipartPreview(tokA, lid, "wechat", null, "bill.csv", csv);
        assertThat(pvA.status()).as(pvA.message()).isEqualTo(200);
        Map<String, Object> itemA = mapList(map(pvA.data()).get("items")).get(0);
        assertThat(str(itemA.get("fromAccountId"))).isEqualTo(accChange);
        assertThat(str(itemA.get("categoryId"))).isEqualTo(catWaimai);

        Resp pvB = multipartPreview(tokB, lid, "wechat", null, "bill.csv", csv);
        assertThat(pvB.status()).as(pvB.message()).isEqualTo(200);
        Map<String, Object> itemB = mapList(map(pvB.data()).get("items")).get(0);
        assertThat(str(itemB.get("fromAccountId"))).isEqualTo(accCash);
        assertThat(str(itemB.get("categoryId"))).isEqualTo(catTangs);

        // 删除：B 不能删 A 的私有规则（不暴露存在性，4006）；A 可以删自己的私有规则
        fail("DELETE", "/api/ledgers/" + lid + "/import-rules/" + privAId, null, tokB, 404, 4006);
        okEmpty("DELETE", "/api/ledgers/" + lid + "/import-rules/" + privAId, null, tokA);

        // scope 非法 → 1005
        fail("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "owner", "matchField", "pay_method", "matchKey", "招商银行(5678)", "targetId", null,
                        "scope", "team"), tokA, 400, 1005);

        // remember 带 scope=private：只对保存人 B 生效，A 的列表看不到
        Map<String, Object> ci = new LinkedHashMap<>();
        ci.put("ledgerId", lid);
        ci.put("externalKey", "no:7200001:o");
        ci.put("externalNo", "7200001");
        ci.put("action", "expense");
        ci.put("date", today);
        ci.put("amount", 3850);
        ci.put("categoryId", catTangs);
        ci.put("fromAccountId", accCash);
        Map<String, Object> res = okMap("POST", "/api/ledgers/" + lid + "/imports",
                body("source", "wechat", "items", List.of(ci), "remember", List.of(
                        body("ruleType", "account", "matchField", "pay_method", "matchKey", "现金", "targetId", accCash,
                                "scope", "private"))), tokB);
        assertThat(num(res.get("imported"))).isEqualTo(1);
        List<Map<String, Object>> rulesA2 = okList("GET", "/api/ledgers/" + lid + "/import-rules", null, tokA);
        assertThat(rulesA2).noneMatch(r -> "现金".equals(r.get("matchKey")));
        List<Map<String, Object>> rulesB2 = okList("GET", "/api/ledgers/" + lid + "/import-rules", null, tokB);
        assertThat(rulesB2).anyMatch(r -> "现金".equals(r.get("matchKey")) && "private".equals(r.get("scope"))
                && accCash.equals(r.get("targetId")));
    }

    @Test
    void skipRuleByPayMethodDefaultsToSkipAndCanRestore() {
        AdminSession admin = createAdmin("importadm4");
        String token = admin.token();
        String lid = createLedger(token, "跳过规则之家", null);

        String accChange = createAccount(token, lid, "零钱", "third_party", null);
        String accBank = createAccount(token, lid, "招商银行", "bank", "1234");
        String catRoot = createCategory(token, lid, "expense", null, "餐饮");
        String catWaimai = createCategory(token, lid, "expense", catRoot, "外卖");

        // 校验：skip 规则只能按支付方式匹配、不接受 targetId
        fail("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "skip", "matchField", "keyword", "matchKey", "零钱"), token, 400, 1005);
        fail("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "skip", "matchField", "pay_method", "matchKey", "零钱", "targetId", accChange),
                token, 400, 1005);

        // 保存 skip 规则：零钱 → 默认跳过（共享）；同键覆盖不新增
        Map<String, Object> rule = okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "skip", "matchField", "pay_method", "matchKey", "零钱"), token);
        assertThat(str(rule.get("ruleType"))).isEqualTo("skip");
        assertThat(rule.get("targetId")).isNull();
        assertThat(str(rule.get("scope"))).isEqualTo("shared");
        String ruleId = str(rule.get("id"));
        okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "skip", "matchField", "pay_method", "matchKey", "零钱", "scope", "shared"), token);
        assertThat(okList("GET", "/api/ledgers/" + lid + "/import-rules", null, token)).hasSize(1);

        // 类别 / 账户映射便于验证恢复入账后能直接记入
        okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "category", "matchField", "keyword", "matchKey", "美团", "targetId", catWaimai), token);
        okMap("POST", "/api/ledgers/" + lid + "/import-rules",
                body("ruleType", "account", "matchField", "pay_method", "matchKey", "招商银行(1234)", "targetId", accBank),
                token);

        byte[] csv = wechatCsv(
                today + " 12:30:45,商户消费,美团,订单A,支出,¥38.50,零钱,支付成功,8200001,M401,",
                today + " 10:00:00,商户消费,美团,订单B,支出,¥25.00,招商银行(1234),支付成功,8200002,M402,");
        Resp pv = multipartPreview(token, lid, "wechat", null, "bill.csv", csv);
        assertThat(pv.status()).as(pv.message()).isEqualTo(200);
        Map<String, Object> data = map(pv.data());
        List<Map<String, Object>> items = mapList(data.get("items"));
        Map<String, Object> r1 = itemByKey(items, "8200001");
        Map<String, Object> r2 = itemByKey(items, "8200002");

        // 规则命中：默认跳过、带 ruleSkip、不记问题，保留原方向建议（改回入账可用）
        assertThat(str(r1.get("action"))).isEqualTo("skip");
        assertThat(str(r1.get("origAction"))).isEqualTo("expense");
        assertThat(values(r1.get("flags"))).contains("ruleSkip");
        assertThat(values(r1.get("issues"))).isEmpty();
        assertThat(r1.get("included")).isEqualTo(false);
        assertThat(str(r1.get("categoryId"))).isEqualTo(catWaimai);
        assertThat(str(r1.get("fromAccountId"))).isEqualTo(accChange);
        // 未命中：正常支出
        assertThat(str(r2.get("action"))).isEqualTo("expense");
        assertThat(str(r2.get("origAction"))).isEqualTo("expense");
        assertThat(values(r2.get("flags"))).doesNotContain("ruleSkip");
        assertThat(r2.get("included")).isEqualTo(true);
        Map<String, Object> stats = map(data.get("stats"));
        assertThat(num(stats.get("included"))).isEqualTo(1);
        assertThat(num(stats.get("skipCount"))).isEqualTo(1);
        assertThat(num(stats.get("blocked"))).isEqualTo(0);

        // 改回入账：按预览保留的建议字段以 expense 提交
        Map<String, Object> ci1 = new LinkedHashMap<>();
        ci1.put("ledgerId", lid);
        ci1.put("externalKey", r1.get("externalKey"));
        ci1.put("externalNo", r1.get("externalNo"));
        ci1.put("action", "expense");
        ci1.put("date", r1.get("date"));
        ci1.put("amount", r1.get("amount"));
        ci1.put("categoryId", r1.get("categoryId"));
        ci1.put("fromAccountId", r1.get("fromAccountId"));
        ci1.put("ownerUserId", r1.get("ownerUserId"));
        Map<String, Object> ci2 = new LinkedHashMap<>();
        ci2.put("ledgerId", lid);
        ci2.put("externalKey", r2.get("externalKey"));
        ci2.put("externalNo", r2.get("externalNo"));
        ci2.put("action", "expense");
        ci2.put("date", r2.get("date"));
        ci2.put("amount", r2.get("amount"));
        ci2.put("categoryId", r2.get("categoryId"));
        ci2.put("fromAccountId", r2.get("fromAccountId"));
        ci2.put("ownerUserId", r2.get("ownerUserId"));
        Map<String, Object> res = okMap("POST", "/api/ledgers/" + lid + "/imports",
                body("source", "wechat", "items", List.of(ci1, ci2)), token);
        assertThat(num(res.get("imported"))).isEqualTo(2);
        assertThat(num(res.get("skipped"))).isEqualTo(0);
        List<Map<String, Object>> recs = mapList(okMap("GET", "/api/ledgers/" + lid + "/records?size=50", null, token)
                .get("items"));
        assertThat(recs).hasSize(2);
        assertThat(num(findByName(okList("GET", "/api/ledgers/" + lid + "/accounts", null, token), "零钱")
                .get("balance"))).isEqualTo(-3850);

        // 再次预览同一文件：已入账行按重复处理，不再叠加 ruleSkip
        Resp pv2 = multipartPreview(token, lid, "wechat", null, "bill.csv", csv);
        assertThat(pv2.status()).as(pv2.message()).isEqualTo(200);
        Map<String, Object> r1b = itemByKey(mapList(map(pv2.data()).get("items")), "8200001");
        assertThat(values(r1b.get("flags"))).contains("duplicate").doesNotContain("ruleSkip");
        assertThat(str(r1b.get("action"))).isEqualTo("expense");
        assertThat(r1b.get("included")).isEqualTo(false);

        // 新增零钱支出按 skip 提交：留痕不入账；再次预览同笔带 prevSkipped + ruleSkip
        byte[] csv2 = wechatCsv(today + " 15:00:00,商户消费,美团,订单C,支出,¥12.00,零钱,支付成功,8200003,M403,");
        Resp pv3 = multipartPreview(token, lid, "wechat", null, "bill2.csv", csv2);
        assertThat(pv3.status()).as(pv3.message()).isEqualTo(200);
        Map<String, Object> r3 = mapList(map(pv3.data()).get("items")).get(0);
        assertThat(str(r3.get("action"))).isEqualTo("skip");
        Map<String, Object> ci3 = new LinkedHashMap<>();
        ci3.put("ledgerId", lid);
        ci3.put("externalKey", r3.get("externalKey"));
        ci3.put("externalNo", r3.get("externalNo"));
        ci3.put("action", r3.get("action"));
        ci3.put("date", r3.get("date"));
        ci3.put("amount", r3.get("amount"));
        Map<String, Object> res3 = okMap("POST", "/api/ledgers/" + lid + "/imports",
                body("source", "wechat", "items", List.of(ci3)), token);
        assertThat(num(res3.get("skipped"))).isEqualTo(1);
        assertThat(num(res3.get("imported"))).isEqualTo(0);
        assertThat(mapList(okMap("GET", "/api/ledgers/" + lid + "/records?size=50", null, token).get("items")))
                .hasSize(2);
        Resp pv4 = multipartPreview(token, lid, "wechat", null, "bill2.csv", csv2);
        assertThat(pv4.status()).as(pv4.message()).isEqualTo(200);
        Map<String, Object> r3b = mapList(map(pv4.data()).get("items")).get(0);
        assertThat(values(r3b.get("flags"))).contains("prevSkipped", "ruleSkip");

        // 删除 skip 规则后，零钱新行恢复为正常支出
        okEmpty("DELETE", "/api/ledgers/" + lid + "/import-rules/" + ruleId, null, token);
        byte[] csv3 = wechatCsv(today + " 16:00:00,商户消费,美团,订单D,支出,¥9.00,零钱,支付成功,8200004,M404,");
        Resp pv5 = multipartPreview(token, lid, "wechat", null, "bill3.csv", csv3);
        assertThat(pv5.status()).as(pv5.message()).isEqualTo(200);
        Map<String, Object> r4 = mapList(map(pv5.data()).get("items")).get(0);
        assertThat(str(r4.get("action"))).isEqualTo("expense");
        assertThat(r4.get("included")).isEqualTo(true);
    }
}
