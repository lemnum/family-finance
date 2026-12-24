package io.github.lemnum.finance.application.domain;

import io.github.lemnum.finance.common.domain.BusinessDate;
import io.github.lemnum.finance.common.domain.CanonicalJson;
import io.github.lemnum.finance.common.domain.Money;
import io.github.lemnum.finance.common.domain.PlanPeriod;
import io.github.lemnum.finance.common.domain.Ulid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 通用值对象与规则：时区适配（Asia/Shanghai）、安全随机源、长度/哈希工具；跨端共享的日期、金额、ULID、规范 JSON 规则已下沉到 common:domain。 */
public final class Core {
    private Core() {}

    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    public static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] INVITE_CHARS = "23456789ABCDEFGHJKMNPQRSTUVWXYZ".toCharArray();

    public static long now() {
        return System.currentTimeMillis();
    }

    public static LocalDate today() {
        return toLocalDate(businessDateOf(System.currentTimeMillis()));
    }

    public static String todayStr() {
        return businessDateOf(System.currentTimeMillis()).toString();
    }

    public static String dateOf(long millis) {
        return businessDateOf(millis).toString();
    }

    /** 取毫秒时刻在 Asia/Shanghai 下的日历日（时区偏移交给业务日期值对象换算）。 */
    private static BusinessDate businessDateOf(long millis) {
        int offsetSeconds = ZONE.getRules().getOffset(Instant.ofEpochMilli(millis)).getTotalSeconds();
        return BusinessDate.fromEpochMillis(millis, offsetSeconds);
    }

    private static LocalDate toLocalDate(BusinessDate date) {
        return LocalDate.of(date.getYear(), date.getMonth(), date.getDay());
    }

    private static BusinessDate toBusinessDate(LocalDate date) {
        BusinessDate d = BusinessDate.of(date.getYear(), date.getMonthValue(), date.getDayOfMonth());
        if (d == null) throw new IllegalStateException("unsupported business date: " + date);
        return d;
    }

    private static BusinessDate parseBusinessDate(String s, int errCode, String msg) {
        BusinessDate d = BusinessDate.parse(s);
        if (d == null) throw ApiException.of(errCode, msg);
        return d;
    }

    public static LocalDate parseDate(String s, int errCode, String msg) {
        return toLocalDate(parseBusinessDate(s, errCode, msg));
    }

    public static void requireBusinessDate(String s, long ledgerCreatedAt, int errCode) {
        if (s == null) throw ApiException.of(errCode, "业务日期不能为空");
        BusinessDate d = parseBusinessDate(s, errCode, "业务日期格式非法");
        BusinessDate created = businessDateOf(ledgerCreatedAt);
        BusinessDate today = businessDateOf(System.currentTimeMillis());
        if (d.isBefore(created) || d.isAfter(today)) {
            throw ApiException.of(errCode, "业务日期超出范围（须在账本创建日与今天之间）");
        }
    }

    /** 按周期推进 n 期；目标月无该日自动取月末（plusMonths 语义）。 */
    public static LocalDate advance(LocalDate date, String period, int n) {
        PlanPeriod p = PlanPeriod.fromCode(period);
        if (p == null) throw ApiException.of(1005, "周期枚举非法");
        return toLocalDate(toBusinessDate(date).plusMonths(p.getMonths() * n));
    }

    public static String advance(String date, String period, int n) {
        return advance(LocalDate.parse(date, DATE_FMT), period, n).format(DATE_FMT);
    }

    public static long roundHalfUpDiv(long numerator, long denominator) {
        return Money.roundHalfUpDiv(numerator, denominator);
    }

    public static String ulid() {
        byte[] random = new byte[10];
        RANDOM.nextBytes(random);
        return Ulid.generate(System.currentTimeMillis(), random);
    }

    public static String inviteCode(int len) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) sb.append(INVITE_CHARS[RANDOM.nextInt(INVITE_CHARS.length)]);
        return sb.toString();
    }

    public static String randomPassword() {
        String chars = "ABCDEFGHJKMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 16; i++) sb.append(chars.charAt(RANDOM.nextInt(chars.length())));
        return sb.toString();
    }

    public static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String sha256Hex(String s) {
        return sha256Hex(utf8(s));
    }

    public static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    public static byte[] unhex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    public static String lower(String s) {
        return s == null ? null : s.toLowerCase(Locale.ROOT);
    }

    public static void checkLen(String s, int max, String field) {
        if (s != null && s.length() > max) {
            throw ApiException.of(1004, field + "长度不能超过 " + max + " 字符");
        }
    }

    public static void requireLen(String s, int max, String field) {
        checkLen(s, max, field);
    }

    public static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** 标准 JSON 字符串字面量转义（规则统一由 common:domain 的 CanonicalJson 提供）。 */
    public static String jsonString(String s) {
        return CanonicalJson.quote(s);
    }

    public static List<String> stringList(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object x : l) if (x != null) out.add(String.valueOf(x));
        }
        return out;
    }
}
