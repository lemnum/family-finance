package io.github.lemnum.finance.application.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.ObjectMapper;

/** JSON 序列化/解析封装（Jackson 3）。 */
public final class JsonUtil {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonUtil() {}

    public static String stringify(Object o) {
        return MAPPER.writeValueAsString(o);
    }

    public static Object parse(String s) {
        if (s == null || s.isBlank()) return null;
        return MAPPER.readValue(s, Object.class);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseMap(String s) {
        if (s == null || s.isBlank()) return null;
        return MAPPER.readValue(s, LinkedHashMap.class);
    }

    @SuppressWarnings("unchecked")
    public static List<Object> parseList(String s) {
        if (s == null || s.isBlank()) return new ArrayList<>();
        return MAPPER.readValue(s, ArrayList.class);
    }

    public static List<String> stringList(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        List<Object> raw = parseList(json);
        List<String> out = new ArrayList<>();
        for (Object o : raw) if (o != null) out.add(String.valueOf(o));
        return out;
    }

    public static List<Map<String, Object>> mapList(String json) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (json == null || json.isBlank()) return out;
        Object raw = parse(json);
        if (raw instanceof Collection<?> c) {
            for (Object o : c) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, Object> copy = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> e : m.entrySet()) copy.put(String.valueOf(e.getKey()), e.getValue());
                    out.add(copy);
                }
            }
        }
        return out;
    }
}
