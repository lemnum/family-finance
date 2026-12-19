package io.github.lemnum.finance.application.domain;

/** 行 Map 读取工具（SQLite 列返回 Integer/Long/String/null）。 */
public final class Rows {
    private Rows() {}

    public static String str(java.util.Map<String, Object> r, String k) {
        if (r == null) return null;
        Object v = r.get(k);
        return v == null ? null : String.valueOf(v);
    }

    public static Long lng(java.util.Map<String, Object> r, String k) {
        if (r == null) return null;
        Object v = r.get(k);
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        return Long.parseLong(String.valueOf(v));
    }

    public static long lng(java.util.Map<String, Object> r, String k, long def) {
        Long v = lng(r, k);
        return v == null ? def : v;
    }

    public static int integer(java.util.Map<String, Object> r, String k, int def) {
        Long v = lng(r, k);
        return v == null ? def : v.intValue();
    }

    public static boolean bool(java.util.Map<String, Object> r, String k) {
        Object v = r == null ? null : r.get(k);
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        return "1".equals(String.valueOf(v)) || "true".equalsIgnoreCase(String.valueOf(v));
    }
}
