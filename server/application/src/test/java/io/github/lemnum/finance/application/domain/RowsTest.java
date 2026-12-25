package io.github.lemnum.finance.application.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RowsTest {

    @Test
    void stringColumnsHandleNullAndNonStringValues() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("s", "abc");
        row.put("n", 123);
        row.put("z", null);
        assertThat(Rows.str(row, "s")).isEqualTo("abc");
        assertThat(Rows.str(row, "n")).isEqualTo("123");
        assertThat(Rows.str(row, "z")).isNull();
        assertThat(Rows.str(row, "missing")).isNull();
        assertThat(Rows.str(null, "s")).isNull();
    }

    @Test
    void numericColumnsAcceptNumbersAndNumericStrings() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("i", 42);
        row.put("l", 9_000_000_000L);
        row.put("s", "17");
        row.put("d", 3.0d);
        row.put("z", null);
        assertThat(Rows.lng(row, "i")).isEqualTo(42L);
        assertThat(Rows.lng(row, "l")).isEqualTo(9_000_000_000L);
        assertThat(Rows.lng(row, "s")).isEqualTo(17L);
        assertThat(Rows.lng(row, "d")).isEqualTo(3L);
        assertThat(Rows.lng(row, "z")).isNull();
        assertThat(Rows.lng(row, "missing")).isNull();
        assertThat(Rows.lng(null, "i")).isNull();

        assertThat(Rows.lng(row, "missing", 7L)).isEqualTo(7L);
        assertThat(Rows.lng(row, "z", 7L)).isEqualTo(7L);
        assertThat(Rows.lng(row, "i", 7L)).isEqualTo(42L);
        assertThat(Rows.integer(row, "i", 0)).isEqualTo(42);
        assertThat(Rows.integer(row, "missing", 5)).isEqualTo(5);
    }

    @Test
    void booleanColumnsAcceptBooleansNumbersAndStrings() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("bt", true);
        row.put("bf", false);
        row.put("one", 1);
        row.put("zero", 0);
        row.put("s1", "1");
        row.put("strue", "TRUE");
        row.put("sfalse", "false");
        row.put("z", null);
        assertThat(Rows.bool(row, "bt")).isTrue();
        assertThat(Rows.bool(row, "bf")).isFalse();
        assertThat(Rows.bool(row, "one")).isTrue();
        assertThat(Rows.bool(row, "zero")).isFalse();
        assertThat(Rows.bool(row, "s1")).isTrue();
        assertThat(Rows.bool(row, "strue")).isTrue();
        assertThat(Rows.bool(row, "sfalse")).isFalse();
        assertThat(Rows.bool(row, "z")).isFalse();
        assertThat(Rows.bool(row, "missing")).isFalse();
        assertThat(Rows.bool(null, "bt")).isFalse();
    }
}
