package io.github.lemnum.finance.application.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 通用值对象与规则（ULID、业务日期、周期推进、限长、十六进制/哈希）。 */
public final class Core {
    private Core() {}

    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    public static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final char[] CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] INVITE_CHARS = "23456789ABCDEFGHJKMNPQRSTUVWXYZ".toCharArray();
    public static final String[] SWITCHABLE_PERMS = {
            "record.write", "plan.write", "budget.write", "asset.write",
            "liability.write", "tag.write", "category.write", "account.write"
    };
    public static final String[] OWNER_ONLY_PERMS = {
            "member.invite", "member.remove", "member.role.write",
            "role.permission.write", "ledger.settings.write"
    };

    public static long now() {
        return System.currentTimeMillis();
    }

    public static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    public static String todayStr() {
        return today().format(DATE_FMT);
    }

    public static String dateOf(long millis) {
        return Instant.ofEpochMilli(millis).atZone(ZONE).toLocalDate().format(DATE_FMT);
    }

    public static LocalDate parseDate(String s, int errCode, String msg) {
        if (s == null || !s.matches("\\d{4}-\\d{2}-\\d{2}")) {
            throw ApiException.of(errCode, msg);
        }
        try {
            return LocalDate.parse(s, DATE_FMT);
        } catch (DateTimeParseException e) {
            throw ApiException.of(errCode, msg);
        }
    }

    public static void requireBusinessDate(String s, long ledgerCreatedAt, int errCode) {
        if (s == null) throw ApiException.of(errCode, "业务日期不能为空");
        LocalDate d = parseDate(s, errCode, "业务日期格式非法");
        if (d.isBefore(LocalDate.parse(dateOf(ledgerCreatedAt), DATE_FMT)) || d.isAfter(today())) {
            throw ApiException.of(errCode, "业务日期超出范围（须在账本创建日与今天之间）");
        }
    }

    /** 按周期推进 n 期；目标月无该日自动取月末（plusMonths 语义）。 */
    public static LocalDate advance(LocalDate date, String period, int n) {
        int months = switch (period) {
            case "month" -> n;
            case "quarter" -> n * 3;
            case "year" -> n * 12;
            default -> throw ApiException.of(1005, "周期枚举非法");
        };
        return date.plusMonths(months);
    }

    public static String advance(String date, String period, int n) {
        return advance(LocalDate.parse(date, DATE_FMT), period, n).format(DATE_FMT);
    }

    public static long roundHalfUpDiv(long numerator, long denominator) {
        return (numerator * 2 + denominator) / (denominator * 2);
    }

    public static String ulid() {
        long ts = System.currentTimeMillis();
        char[] out = new char[26];
        for (int i = 9; i >= 0; i--) {
            out[i] = CROCKFORD[(int) (ts & 31)];
            ts >>>= 5;
        }
        byte[] rand = new byte[10];
        RANDOM.nextBytes(rand);
        // 80 bit -> 16 chars
        int bitBuf = 0, bits = 0, idx = 10;
        for (byte b : rand) {
            bitBuf = (bitBuf << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5 && idx < 26) {
                bits -= 5;
                out[idx++] = CROCKFORD[(bitBuf >> bits) & 31];
            }
        }
        while (idx < 26) out[idx++] = CROCKFORD[0];
        return new String(out);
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

    /** 标准 JSON 字符串字面量转义（UTF-8 原文保留，控制字符转 \\u）。 */
    public static String jsonString(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    public static List<String> stringList(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object x : l) if (x != null) out.add(String.valueOf(x));
        }
        return out;
    }
}
