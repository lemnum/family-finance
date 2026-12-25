package io.github.lemnum.finance.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.lemnum.finance.application.port.BillReadException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 账单解析纯函数单测：表头定位、列归一、金额/日期解析、去重键、退款/关闭判定。 */
class ImportSupportTest {

    private static List<String> row(String... cells) {
        return new ArrayList<>(List.of(cells));
    }

    private static List<String> wechatHeader() {
        return row("交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)", "支付方式", "当前状态",
                "交易单号", "商户单号", "备注");
    }

    @Test
    void parsesWechatStyleSheetWithPreambleAndFooter() {
        List<List<String>> sheet = new ArrayList<>();
        sheet.add(row("微信支付账单明细"));
        sheet.add(row("微信昵称：[xxx]"));
        sheet.add(row("起止时间：[2026-12-01 00:00:00] 至 [2026-12-31 23:59:59]"));
        sheet.add(row("----------------------微信支付账单明细列表--------------------"));
        sheet.add(wechatHeader());
        sheet.add(row("2026-12-20 12:30:45", "商户消费", "美团", "美团外卖订单", "支出", "¥38.50", "零钱", "支付成功",
                "4200001", "M001", "/"));
        sheet.add(row("2026-12-21 08:00:00", "微信红包", "张三", "微信红包", "收入", "¥200.00", "零钱", "已存入零钱",
                "4200002", "M002", ""));
        sheet.add(row("2026-12-22 09:10:00", "零钱通", "零钱通", "转入零钱通", "不计收支", "¥1000.00", "招商银行(1234)",
                "支付成功", "4200003", "M003", ""));
        sheet.add(row("2026-12-23 10:00:00", "零钱提现", "零钱提现", "", "不计收支", "¥500.00", "零钱", "已到账",
                "4200004", "M004", ""));
        sheet.add(row("----------------------共4笔记录----------------------"));
        sheet.add(row("支出：2笔 共¥1018.50"));

        List<ImportSupport.RawRow> rows = ImportSupport.parseSheets(List.of(sheet));
        assertThat(rows).hasSize(4);

        ImportSupport.RawRow r0 = rows.get(0);
        assertThat(r0.date).isEqualTo("2026-12-20");
        assertThat(r0.direction).isEqualTo("expense");
        assertThat(r0.amount).isEqualTo(3850L);
        assertThat(r0.counterparty).isEqualTo("美团");
        assertThat(r0.goods).isEqualTo("美团外卖订单");
        assertThat(r0.payMethod).isEqualTo("零钱");
        assertThat(r0.status).isEqualTo("支付成功");
        assertThat(r0.orderNo).isEqualTo("4200001");
        assertThat(r0.rowNo).isEqualTo(1);

        ImportSupport.RawRow r1 = rows.get(1);
        assertThat(r1.direction).isEqualTo("income");
        assertThat(r1.amount).isEqualTo(20000L);

        ImportSupport.RawRow r2 = rows.get(2);
        assertThat(r2.direction).isEqualTo("neutral");
        assertThat(r2.amount).isEqualTo(100000L);
        assertThat(r2.payMethod).isEqualTo("招商银行(1234)");
    }

    @Test
    void parsesAlipayStyleSheetByColumnNameNotOrder() {
        // 列顺序与微信不同，且金额列名带全角括号
        List<String> header = row("交易时间", "交易分类", "交易对方", "对方账号", "商品说明", "收/支", "金额（元）",
                "收/付款方式", "交易状态", "交易订单号", "商家订单号", "备注");
        List<List<String>> sheet = new ArrayList<>();
        sheet.add(row("支付宝电子客户回单"));
        sheet.add(row("导出信息："));
        sheet.add(header);
        sheet.add(row("2026-12-20 00:00:00", "餐饮美食", "老乡鸡", "", "老乡鸡-午餐", "支出", "28.00", "余额宝",
                "交易成功", "2026122022001", "T001", ""));
        sheet.add(row("2026-12-21 00:00:00", "投资理财", "余额宝", "", "余额宝-单次转入", "不计收支", "200.00", "余额",
                "交易成功", "2026122122002", "", ""));
        sheet.add(row("共2笔记录"));

        List<ImportSupport.RawRow> rows = ImportSupport.parseSheets(List.of(sheet));
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).date).isEqualTo("2026-12-20");
        assertThat(rows.get(0).platformCategory).isEqualTo("餐饮美食");
        assertThat(rows.get(0).direction).isEqualTo("expense");
        assertThat(rows.get(0).amount).isEqualTo(2800L);
        assertThat(rows.get(0).payMethod).isEqualTo("余额宝");
        assertThat(rows.get(0).orderNo).isEqualTo("2026122022001");
        assertThat(rows.get(1).direction).isEqualTo("neutral");
    }

    @Test
    void throwsWhenNoHeaderFound() {
        List<List<String>> sheet = List.of(row("随便", "一个", "文件"), row("1", "2", "3"));
        assertThatThrownBy(() -> ImportSupport.parseSheets(List.of(sheet)))
                .isInstanceOf(BillReadException.class)
                .hasMessageContaining("找不到");
        assertThatThrownBy(() -> ImportSupport.parseSheets(List.of())).isInstanceOf(BillReadException.class);
    }

    @Test
    void parsesAmountsToCents() {
        assertThat(ImportSupport.parseAmountCents("¥1,234.50")).isEqualTo(123450L);
        assertThat(ImportSupport.parseAmountCents("0.10")).isEqualTo(10L);
        assertThat(ImportSupport.parseAmountCents("12")).isEqualTo(1200L);
        assertThat(ImportSupport.parseAmountCents("-5.5")).isEqualTo(550L);
        assertThat(ImportSupport.parseAmountCents("abc")).isNull();
        assertThat(ImportSupport.parseAmountCents("")).isNull();
        assertThat(ImportSupport.parseAmountCents(null)).isNull();
    }

    @Test
    void parsesDatePartAndExcelSerial() {
        assertThat(ImportSupport.parseDatePart("2026-12-20 12:30:45")).isEqualTo("2026-12-20");
        assertThat(ImportSupport.parseDatePart("2026/1/5 09:00")).isEqualTo("2026-01-05");
        assertThat(ImportSupport.parseDatePart("2026年1月5日 09:00")).isEqualTo("2026-01-05");
        assertThat(ImportSupport.parseDatePart("46376")).isEqualTo("2026-12-20");
        assertThat(ImportSupport.parseDatePart("2026-02-30 10:00:00")).isNull();
        assertThat(ImportSupport.parseDatePart("")).isNull();
    }

    @Test
    void externalKeyPrefersOrderNoElseContentHash() {
        ImportSupport.RawRow r = new ImportSupport.RawRow();
        r.direction = "expense";
        r.orderNo = "4200001";
        assertThat(ImportSupport.externalKey(r, ImportSupport.WECHAT)).isEqualTo("no:4200001:o");

        r.direction = "income";
        assertThat(ImportSupport.externalKey(r, ImportSupport.WECHAT)).isEqualTo("no:4200001:i");

        ImportSupport.RawRow n = new ImportSupport.RawRow();
        n.direction = "neutral";
        n.orderNo = "";
        n.dateTimeRaw = "2026-12-20 12:30:45";
        n.amountRaw = "¥10.00";
        n.payMethod = "零钱";
        n.counterparty = "x";
        n.goods = "y";
        String k1 = ImportSupport.externalKey(n, ImportSupport.WECHAT);
        String k2 = ImportSupport.externalKey(n, ImportSupport.WECHAT);
        assertThat(k1).startsWith("h:wechat:").isEqualTo(k2).hasSizeLessThan(60);
        n.goods = "z";
        assertThat(ImportSupport.externalKey(n, ImportSupport.WECHAT)).isNotEqualTo(k1);

        // Excel 文本单号前导单引号与空格需清洗
        r.orderNo = " '4200009 ";
        assertThat(ImportSupport.externalKey(r, ImportSupport.WECHAT)).isEqualTo("no:4200009:i");
    }

    @Test
    void detectsRefundClosedAndTail() {
        ImportSupport.RawRow r = new ImportSupport.RawRow();
        r.direction = "income";
        r.goods = "退款-美团外卖";
        assertThat(ImportSupport.isRefundRow(r)).isTrue();
        r.direction = "expense";
        assertThat(ImportSupport.isRefundRow(r)).isFalse();
        r.status = "交易关闭";
        assertThat(ImportSupport.isClosedRow(r)).isTrue();
        r.status = "支付成功";
        assertThat(ImportSupport.isClosedRow(r)).isFalse();
        assertThat(ImportSupport.tailFromPayMethod("招商银行(1234)")).isEqualTo("1234");
        assertThat(ImportSupport.tailFromPayMethod("零钱")).isNull();
    }
}
