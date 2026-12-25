package io.github.lemnum.finance.application.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BodyTest {

    private static ApiException apiException(Throwable t) {
        return (ApiException) t;
    }

    private static Map<String, Object> raw(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    @Test
    void nullRawBecomesEmptyBody() {
        Body b = Body.of(null);
        assertThat(b.isEmpty()).isTrue();
        assertThat(b.has("x")).isFalse();
        assertThat(b.get("x")).isNull();
        assertThat(b.raw()).isEmpty();
    }

    @Test
    void requiredAndOptionalStrings() {
        Body b = Body.of(raw("name", "小明", "n", 3, "blank", "  "));
        assertThat(b.has("name")).isTrue();
        assertThat(b.isEmpty()).isFalse();
        assertThat(b.str("name", "名称")).isEqualTo("小明");
        assertThat(b.optStr("name")).isEqualTo("小明");
        assertThat(b.optStr("missing")).isNull();
        assertThat(b.str("blank", "备注")).isEqualTo("  ");

        assertThatThrownBy(() -> b.str("missing", "名称"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(apiException(e).code()).isEqualTo(1001))
                .hasMessage("名称不能为空");
        assertThatThrownBy(() -> b.str("n", "名称"))
                .isInstanceOf(ApiException.class)
                .hasMessage("名称格式错误");
        assertThatThrownBy(() -> b.optStr("n"))
                .isInstanceOf(ApiException.class)
                .hasMessage("n格式错误");
        assertThatThrownBy(() -> b.str("blank", "不能为空字段"))
                .isInstanceOf(ApiException.class)
                .hasMessage("不能为空字段不能为空");
    }

    @Test
    void numericConversionsRejectFractionsStringsAndOverflow() {
        Body b = Body.of(raw(
                "i", 5,
                "l", 5L,
                "d", 5.0d,
                "half", 5.5d,
                "str", "5",
                "big", 3_000_000_000L,
                "negBig", -3_000_000_000L));
        assertThat(b.optLong("i", "数量")).isEqualTo(5L);
        assertThat(b.optLong("l", "数量")).isEqualTo(5L);
        assertThat(b.optLong("d", "数量")).isEqualTo(5L);
        assertThat(b.optLong("missing", "数量")).isNull();
        assertThat(b.requireLong("i", "数量")).isEqualTo(5L);
        assertThat(b.optInt("i", "数量")).isEqualTo(5);
        assertThat(b.optInt("missing", "数量")).isNull();

        assertThatThrownBy(() -> b.optLong("half", "数量"))
                .isInstanceOf(ApiException.class)
                .hasMessage("数量须为整数");
        assertThatThrownBy(() -> b.optLong("str", "数量"))
                .isInstanceOf(ApiException.class)
                .hasMessage("数量须为整数");
        assertThatThrownBy(() -> b.requireLong("missing", "数量"))
                .isInstanceOf(ApiException.class)
                .hasMessage("数量不能为空");
        assertThatThrownBy(() -> b.optInt("big", "数量"))
                .isInstanceOf(ApiException.class)
                .hasMessage("数量超出范围");
        assertThatThrownBy(() -> b.optInt("negBig", "数量"))
                .isInstanceOf(ApiException.class)
                .hasMessage("数量超出范围");

        assertThat(b.optIntStrict("i", "数量", 1013)).isEqualTo(5);
        assertThatThrownBy(() -> b.optIntStrict("half", "数量", 1013))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(apiException(e).code()).isEqualTo(1013))
                .hasMessage("数量须为整数");
    }

    @Test
    void booleansAcceptJsonBooleanAndNumbersOnly() {
        Body b = Body.of(raw("t", true, "f", false, "one", 1, "zero", 0, "s", "true"));
        assertThat(b.optBool("t")).isTrue();
        assertThat(b.optBool("f")).isFalse();
        assertThat(b.optBool("one")).isTrue();
        assertThat(b.optBool("zero")).isFalse();
        assertThat(b.optBool("missing")).isNull();
        assertThat(b.requireBool("t", "开关")).isTrue();
        assertThatThrownBy(() -> b.optBool("s"))
                .isInstanceOf(ApiException.class)
                .hasMessage("s须为布尔值");
        assertThatThrownBy(() -> b.requireBool("missing", "开关"))
                .isInstanceOf(ApiException.class)
                .hasMessage("开关不能为空");
    }

    @Test
    void listsAndMapsValidateElementTypes() {
        List<Object> strings = new ArrayList<>(List.of("a", "b"));
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("k", 1);
        Body b = Body.of(raw("tags", strings, "map", map, "ints", List.of(1), "str", "x", "nulls", null));

        assertThat(b.optStringList("tags")).containsExactly("a", "b");
        assertThat(b.optStringList("nulls")).isNull();
        assertThat(b.optMap("map")).containsEntry("k", 1);
        assertThat(b.optMap("nulls")).isNull();
        assertThat(b.optList("tags", "标签")).containsExactly("a", "b");
        assertThat(b.optList("nulls", "标签")).isNull();

        assertThatThrownBy(() -> b.optStringList("str"))
                .isInstanceOf(ApiException.class)
                .hasMessage("str须为数组");
        assertThatThrownBy(() -> b.optStringList("ints"))
                .isInstanceOf(ApiException.class)
                .hasMessage("ints元素须为字符串");
        assertThatThrownBy(() -> b.optMap("str"))
                .isInstanceOf(ApiException.class)
                .hasMessage("str须为对象");
        assertThatThrownBy(() -> b.optList("str", "标签"))
                .isInstanceOf(ApiException.class)
                .hasMessage("标签须为数组");
    }
}
