package io.github.lemnum.finance.application.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonUtilTest {

    @Test
    void stringifyAndParseRoundTrip() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("a", 1);
        m.put("b", "中文");
        m.put("c", List.of(1, 2, 3));
        String json = JsonUtil.stringify(m);
        assertThat(json).contains("\"a\":1").contains("\"b\":\"中文\"").contains("\"c\":[1,2,3]");
        assertThat(JsonUtil.parseMap(json)).containsEntry("a", 1).containsEntry("b", "中文");
        assertThat(JsonUtil.parse(json)).isInstanceOf(Map.class);
        assertThat(JsonUtil.stringify(null)).isEqualTo("null");
    }

    @Test
    void nullAndBlankInputsReturnEmptyDefaults() {
        assertThat(JsonUtil.parse(null)).isNull();
        assertThat(JsonUtil.parse("  ")).isNull();
        Map<String, Object> map = JsonUtil.parseMap(null);
        assertThat(map).isNull();
        assertThat(JsonUtil.parseMap(" ")).isNull();
        List<Object> list = JsonUtil.parseList(null);
        assertThat(list).isEmpty();
        assertThat(JsonUtil.parseList("")).isEmpty();
        assertThat(JsonUtil.stringList(null)).isEmpty();
        assertThat(JsonUtil.stringList(" ")).isEmpty();
        List<Map<String, Object>> rows = JsonUtil.mapList(null);
        assertThat(rows).isEmpty();
        assertThat(JsonUtil.mapList("")).isEmpty();
    }

    @Test
    void listAdaptorsCoerceAndFilterElements() {
        assertThat(JsonUtil.parseList("[1,\"a\"]")).containsExactly(1, "a");
        assertThat(JsonUtil.stringList("[\"a\",null,\"b\"]")).containsExactly("a", "b");
        assertThat(JsonUtil.mapList("[{\"a\":1},{\"b\":\"x\"}]")).hasSize(2).first()
                .isInstanceOf(Map.class);
        assertThat(JsonUtil.mapList("{\"a\":1}")).isEmpty(); // 非数组
        assertThat(JsonUtil.mapList("[1, null]")).isEmpty(); // 非对象元素被忽略
    }
}
