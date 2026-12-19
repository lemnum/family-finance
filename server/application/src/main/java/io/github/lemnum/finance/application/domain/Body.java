package io.github.lemnum.finance.application.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 请求体包装：区分「未传」与「传 null」，并做基础类型校验。 */
public final class Body {
    private final Map<String, Object> raw;

    private Body(Map<String, Object> raw) {
        this.raw = raw == null ? new LinkedHashMap<>() : raw;
    }

    public static Body of(Map<String, Object> raw) {
        return new Body(raw);
    }

    public boolean has(String key) {
        return raw.containsKey(key);
    }

    public Object get(String key) {
        return raw.get(key);
    }

    public String str(String key, String name) {
        Object v = raw.get(key);
        if (v == null) throw ApiException.of(1001, name + "不能为空");
        if (!(v instanceof String s)) throw ApiException.of(1001, name + "格式错误");
        if (s.isBlank() && name.contains("不能为空")) throw ApiException.of(1001, name + "不能为空");
        return s;
    }

    public String optStr(String key) {
        Object v = raw.get(key);
        if (v == null) return null;
        if (!(v instanceof String s)) throw ApiException.of(1001, key + "格式错误");
        return s;
    }

    public Long optLong(String key, String name) {
        Object v = raw.get(key);
        if (v == null) return null;
        if (v instanceof Number n) {
            double d = n.doubleValue();
            if (d != Math.rint(d)) throw ApiException.of(1001, name + "须为整数");
            return n.longValue();
        }
        throw ApiException.of(1001, name + "须为整数");
    }

    public long requireLong(String key, String name) {
        Long v = optLong(key, name);
        if (v == null) throw ApiException.of(1001, name + "不能为空");
        return v;
    }

    public Integer optInt(String key, String name) {
        Long l = optLong(key, name);
        if (l == null) return null;
        if (l > Integer.MAX_VALUE || l < Integer.MIN_VALUE) throw ApiException.of(1001, name + "超出范围");
        return l.intValue();
    }

    public Integer optIntStrict(String key, String name, int errCode) {
        try {
            return optInt(key, name);
        } catch (ApiException e) {
            throw ApiException.of(errCode, e.getMessage());
        }
    }

    public Boolean optBool(String key) {
        Object v = raw.get(key);
        if (v == null) return null;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        throw ApiException.of(1001, key + "须为布尔值");
    }

    public boolean requireBool(String key, String name) {
        Boolean b = optBool(key);
        if (b == null) throw ApiException.of(1001, name + "不能为空");
        return b;
    }

    public List<String> optStringList(String key) {
        Object v = raw.get(key);
        if (v == null) return null;
        if (!(v instanceof List<?> list)) throw ApiException.of(1001, key + "须为数组");
        List<String> out = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof String s)) throw ApiException.of(1001, key + "元素须为字符串");
            out.add(s);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> optMap(String key) {
        Object v = raw.get(key);
        if (v == null) return null;
        if (!(v instanceof Map<?, ?> m)) throw ApiException.of(1001, key + "须为对象");
        return (Map<String, Object>) m;
    }

    public List<Object> optList(String key, String name) {
        Object v = raw.get(key);
        if (v == null) return null;
        if (!(v instanceof List<?> list)) throw ApiException.of(1001, name + "须为数组");
        return new ArrayList<>(list);
    }

    public boolean isEmpty() {
        return raw.isEmpty();
    }

    public Map<String, Object> raw() {
        return raw;
    }
}
