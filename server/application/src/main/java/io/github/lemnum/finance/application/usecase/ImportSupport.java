package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.port.BillReadException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 账单解析纯函数（微信支付 / 支付宝「个人对账」账单）：
 * 定位表头、按列名归一字段、金额（分）与日期解析、外部去重键。
 * 不碰数据库、不依赖 Spring，便于单测。
 */
public final class ImportSupport {

    public static final int MAX_ROWS = 5000;
    public static final String WECHAT = "wechat";
    public static final String ALIPAY = "alipay";

    private static final Pattern DATE_SEP = Pattern.compile("^(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})");
    private static final Pattern DATE_CN = Pattern.compile("^(\\d{4})年(\\d{1,2})月(\\d{1,2})日");

    private ImportSupport() {}

    public static boolean validSource(String s) {
        return WECHAT.equals(s) || ALIPAY.equals(s);
    }

    /** 账单中的一行交易（已归一；date / amount 为 null 表示该字段解析失败）。 */
    public static final class RawRow {
        public int rowNo;              // 数据行序号（从 1 起，按表头后顺序）
        public String dateTimeRaw;     // 交易时间原文
        public String date;            // yyyy-MM-dd，解析失败为 null
        public String type;            // 交易类型 / 交易分类
        public String platformCategory; // 平台消费分类（支付宝「交易分类」，微信为空）
        public String counterparty;    // 交易对方
        public String goods;           // 商品 / 商品说明
        public String direction;       // expense / income / neutral
        public String status;          // 交易状态 / 当前状态
        public String payMethod;       // 支付方式 / 收付款方式
        public String orderNo;         // 交易单号 / 交易订单号
        public String merchantNo;      // 商户单号 / 商家订单号
        public String remark;
        public String amountRaw;
        public Long amount;            // 分；解析失败为 null
    }

    /** 去首尾空白与全角/半角空格，去 BOM。 */
    public static String norm(String s) {
        if (s == null) return "";
        return s.replace("\uFEFF", "").replace(" ", "").replace("\u3000", "").trim();
    }

    /** 在多张表里挑第一张含交易表头的表，返回交易行（保序，跳过表头前的说明行与表尾汇总行）。 */
    public static List<RawRow> parseSheets(List<List<List<String>>> sheets) {
        if (sheets == null || sheets.isEmpty()) throw new BillReadException("账单文件为空");
        for (List<List<String>> sheet : sheets) {
            List<RawRow> rows = tryParseSheet(sheet);
            if (rows != null) return rows;
        }
        throw new BillReadException("未识别为微信/支付宝账单文件：找不到包含「交易时间」「收/支」「金额」的表头");
    }

    private static List<RawRow> tryParseSheet(List<List<String>> sheet) {
        if (sheet == null || sheet.isEmpty()) return null;
        int limit = Math.min(sheet.size(), 60);
        for (int i = 0; i < limit; i++) {
            MapCols cols = matchHeader(sheet.get(i));
            if (cols == null) continue;
            List<RawRow> out = new ArrayList<>();
            int rowNo = 0;
            for (int r = i + 1; r < sheet.size(); r++) {
                RawRow raw = toRawRow(sheet.get(r), cols, rowNo + 1);
                if (raw == null) continue;
                rowNo++;
                raw.rowNo = rowNo;
                out.add(raw);
            }
            return out;
        }
        return null;
    }

    /** 表头列位置（按列名匹配，不写死列序，兼容新旧版本账单）。 */
    static final class MapCols {
        int date = -1;
        int direction = -1;
        int amount = -1;
        int type = -1;
        int platformCategory = -1;
        int counterparty = -1;
        int goods = -1;
        int payMethod = -1;
        int status = -1;
        int orderNo = -1;
        int merchantNo = -1;
        int remark = -1;
    }

    private static MapCols matchHeader(List<String> header) {
        if (header == null || header.isEmpty()) return null;
        List<String> hs = new ArrayList<>(header.size());
        for (String cell : header) hs.add(norm(cell));

        MapCols c = new MapCols();
        c.date = findIdx(hs, h -> h.contains("交易时间"));
        if (c.date < 0) c.date = findIdx(hs, h -> h.contains("付款时间"));
        if (c.date < 0) c.date = findIdx(hs, h -> h.equals("交易创建时间") || h.equals("创建时间"));
        c.direction = findIdx(hs, h -> h.equals("收/支") || h.equals("收支"));
        c.amount = findIdx(hs, h -> h.startsWith("金额"));
        if (c.date < 0 || c.direction < 0 || c.amount < 0) return null;

        c.type = findIdx(hs, h -> h.equals("交易类型") || h.equals("交易分类") || h.equals("类型"));
        c.platformCategory = findIdx(hs, h -> h.equals("交易分类"));
        c.counterparty = findIdx(hs, h -> h.equals("交易对方"));
        c.goods = findIdx(hs, h -> h.startsWith("商品"));
        c.payMethod = findIdx(hs, h -> h.contains("支付方式") || h.contains("收/付款方式") || h.contains("收付款方式"));
        c.status = findIdx(hs, h -> h.contains("当前状态") || h.contains("交易状态") || h.equals("状态"));
        c.orderNo = findIdx(hs, h -> h.contains("交易单号") || h.contains("交易订单号") || h.equals("交易号"));
        c.merchantNo = findIdx(hs, h -> h.contains("商户单号") || h.contains("商家订单号"));
        c.remark = findIdx(hs, h -> h.equals("备注"));
        return c;
    }

    private static int findIdx(List<String> hs, java.util.function.Predicate<String> p) {
        for (int i = 0; i < hs.size(); i++) {
            if (p.test(hs.get(i))) return i;
        }
        return -1;
    }

    private static String cell(List<String> row, int idx) {
        if (row == null || idx < 0 || idx >= row.size()) return "";
        String v = row.get(idx);
        return v == null ? "" : v.trim();
    }

    private static RawRow toRawRow(List<String> row, MapCols cols, int rowNo) {
        if (row == null || row.isEmpty()) return null;
        String dirRaw = norm(cell(row, cols.direction));
        String amountRaw = cell(row, cols.amount);
        Long amount = parseAmountCents(amountRaw);
        boolean candidate = amount != null || !dirRaw.isEmpty();
        if (!candidate) return null; // 说明行 / 汇总行 / 空行

        RawRow r = new RawRow();
        r.rowNo = rowNo;
        r.dateTimeRaw = cell(row, cols.date);
        r.date = parseDatePart(r.dateTimeRaw);
        r.type = cell(row, cols.type);
        r.platformCategory = cols.platformCategory >= 0 ? cell(row, cols.platformCategory) : "";
        r.counterparty = cell(row, cols.counterparty);
        r.goods = cell(row, cols.goods);
        r.status = cell(row, cols.status);
        r.payMethod = cell(row, cols.payMethod);
        r.orderNo = cell(row, cols.orderNo);
        r.merchantNo = cell(row, cols.merchantNo);
        r.remark = cell(row, cols.remark);
        r.amountRaw = amountRaw;
        r.amount = amount;
        if ("支出".equals(dirRaw)) r.direction = "expense";
        else if ("收入".equals(dirRaw)) r.direction = "income";
        else r.direction = "neutral";
        return r;
    }

    /** 「¥1,234.50」/「1234.5」→ 分；无法解析返回 null。 */
    public static Long parseAmountCents(String raw) {
        if (raw == null) return null;
        String s = raw.replace("\uFEFF", "").replace("¥", "").replace("￥", "")
                .replace(",", "").replace("，", "").replace(" ", "").replace("元", "").trim();
        if (s.isEmpty()) return null;
        try {
            BigDecimal v = new BigDecimal(s);
            if (v.signum() < 0) v = v.negate();
            return v.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
        } catch (Exception e) {
            return null;
        }
    }

    /** 「2026-01-05 12:30:00」「2026/1/5 12:30」→「2026-01-05」；解析失败返回 null。 */
    public static String parseDatePart(String raw) {
        if (raw == null) return null;
        String s = raw.replace("\uFEFF", "").trim();
        if (s.isEmpty()) return null;
        Matcher m = DATE_SEP.matcher(s);
        if (!m.find()) {
            m = DATE_CN.matcher(s);
            if (!m.find()) {
                // xlsx 里日期可能存成 Excel 序列号（1900 日期系统，1900-01-01 起）；纯数字时按序列号兜底
                if (s.matches("^\\d{5}(\\.\\d+)?$")) {
                    try {
                        double serial = Double.parseDouble(s);
                        LocalDate d = LocalDate.of(1899, 12, 30).plusDays((long) Math.floor(serial));
                        return String.format("%04d-%02d-%02d", d.getYear(), d.getMonthValue(), d.getDayOfMonth());
                    } catch (Exception e) {
                        return null;
                    }
                }
                return null;
            }
        }
        try {
            int y = Integer.parseInt(m.group(1));
            int mo = Integer.parseInt(m.group(2));
            int d = Integer.parseInt(m.group(3));
            LocalDate date = LocalDate.of(y, mo, d);
            return String.format("%04d-%02d-%02d", date.getYear(), date.getMonthValue(), date.getDayOfMonth());
        } catch (Exception e) {
            return null;
        }
    }

    /** 收入行且带有「退款」字样 → 退款候选行（需匹配原支出后才可入账）。 */
    public static boolean isRefundRow(RawRow r) {
        if (!"income".equals(r.direction)) return false;
        return containsAny(r.goods, "退款") || containsAny(r.type, "退款") || containsAny(r.status, "退款")
                || containsAny(r.remark, "退款");
    }

    /** 支出/收入行状态里带「退款」→ 提示用户核对（不阻塞）。 */
    public static boolean hasRefundStatus(RawRow r) {
        return ("expense".equals(r.direction) || "income".equals(r.direction)) && containsAny(r.status, "退款");
    }

    /** 交易关闭/失败/撤销类行：不参与收支，默认跳过。 */
    public static boolean isClosedRow(RawRow r) {
        String st = norm(r.status);
        if (st.isEmpty()) return false;
        return st.contains("交易关闭") || st.contains("已关闭") || st.contains("支付失败") || st.contains("已撤销")
                || st.contains("交易失败") || st.contains("已取消");
    }

    public static boolean containsAny(String hay, String needle) {
        return hay != null && !needle.isEmpty() && hay.contains(needle);
    }

    /** 去重键：优先「平台交易单号 + 方向」；无单号时退化为行内容哈希。 */
    public static String externalKey(RawRow r, String source) {
        String no = cleanNo(r.orderNo);
        String dirChar = "expense".equals(r.direction) ? "o" : "income".equals(r.direction) ? "i" : "t";
        if (!no.isEmpty()) return "no:" + no + ":" + dirChar;
        String basis = nullToEmpty(r.dateTimeRaw) + "|" + nullToEmpty(r.direction) + "|" + nullToEmpty(r.amountRaw)
                + "|" + nullToEmpty(r.payMethod) + "|" + nullToEmpty(r.counterparty) + "|" + nullToEmpty(r.goods);
        return "h:" + source + ":" + Core.sha256Hex(basis).substring(0, 40);
    }

    /** 单号清洗：去空白、去 Excel 文本前导单引号。 */
    public static String cleanNo(String s) {
        if (s == null) return "";
        String out = s.replace("\uFEFF", "").replace(" ", "").replace("\u3000", "").trim();
        if (out.startsWith("'")) out = out.substring(1);
        return out;
    }

    /** 从「招商银行(9876)」这类支付方式里提取 4 位尾号。 */
    public static String tailFromPayMethod(String payMethod) {
        if (payMethod == null) return null;
        Matcher m = Pattern.compile("[(（](\\d{4})[)）]").matcher(payMethod);
        if (m.find()) return m.group(1);
        return null;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
