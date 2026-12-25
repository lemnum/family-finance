package io.github.lemnum.finance.application.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class CoreTest {

    private static final long MILLIS_2026_12_25_SHANGHAI = 1798128000000L;

    @Test
    void dateOfAndTodayUseAsiaShanghaiCalendarDay() {
        assertThat(Core.dateOf(MILLIS_2026_12_25_SHANGHAI)).isEqualTo("2026-12-25");
        assertThat(Core.today()).isEqualTo(LocalDate.now(ZoneId.of("Asia/Shanghai")));
        assertThat(Core.todayStr()).isEqualTo(Core.today().toString());
        assertThat(Core.now()).isPositive();
    }

    @Test
    void parseDateAndRequireBusinessDateValidateRange() {
        assertThat(Core.parseDate("2026-12-25", 1003, "业务日期格式非法"))
                .isEqualTo(LocalDate.of(2026, 12, 25));
        assertThatThrownBy(() -> Core.parseDate("2026-02-30", 1003, "业务日期格式非法"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(1003))
                .hasMessage("业务日期格式非法");

        // 账本创建日取 2026-12-14，今天与昨天都落在 [创建日, 今天] 内
        long created = MILLIS_2026_12_25_SHANGHAI - 11L * 86400_000L;
        String today = Core.todayStr();
        String yesterday = LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(1).toString();
        Core.requireBusinessDate(today, created, 1003);
        Core.requireBusinessDate(yesterday, created, 1003);
        assertThatThrownBy(() -> Core.requireBusinessDate(null, created, 1003))
                .isInstanceOf(ApiException.class)
                .hasMessage("业务日期不能为空");
        assertThatThrownBy(() -> Core.requireBusinessDate("bad", created, 1003))
                .isInstanceOf(ApiException.class)
                .hasMessage("业务日期格式非法");
        assertThatThrownBy(() -> Core.requireBusinessDate("2026-12-13", created, 1003))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("业务日期超出范围");
        assertThatThrownBy(() -> Core.requireBusinessDate("2999-01-01", created, 1003))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("业务日期超出范围");
    }

    @Test
    void advanceClampsMonthEndAndRejectsUnknownPeriod() {
        assertThat(Core.advance(LocalDate.of(2026, 1, 31), "month", 1)).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(Core.advance(LocalDate.of(2024, 1, 31), "month", 1)).isEqualTo(LocalDate.of(2024, 2, 29));
        assertThat(Core.advance("2026-01-31", "quarter", 1)).isEqualTo("2026-04-30");
        assertThat(Core.advance("2024-02-29", "year", 1)).isEqualTo("2025-02-28");
        assertThatThrownBy(() -> Core.advance(LocalDate.of(2026, 1, 1), "week", 1))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(1005));
    }

    @Test
    void halfUpDivisionDelegatesToDomainMoney() {
        assertThat(Core.roundHalfUpDiv(10000, 3)).isEqualTo(3333L);
        assertThat(Core.roundHalfUpDiv(1, 2)).isEqualTo(1L);
        assertThat(Core.roundHalfUpDiv(1, 3)).isEqualTo(0L);
    }

    @Test
    void generatedIdentifiersFollowContractAlphabets() {
        String ulid = Core.ulid();
        assertThat(ulid).hasSize(26);
        assertThat(ulid).matches("[0-9A-Z]{26}");

        String code = Core.inviteCode(8);
        assertThat(code).hasSize(8);
        assertThat(code).matches("[2-9A-Z]{8}");
        assertThat(code).doesNotContain("0", "1", "I", "L", "O");
        assertThat(Core.inviteCode(0)).isEmpty();

        String password = Core.randomPassword();
        assertThat(password).hasSize(16);
        assertThat(password).matches("[A-Za-z2-9]{16}");
    }

    @Test
    void sha256AndHexRoundTrip() {
        assertThat(Core.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(Core.sha256Hex("")).isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        byte[] bytes = {(byte) 0x00, (byte) 0x0f, (byte) 0xff, (byte) 0x10};
        assertThat(Core.hex(bytes)).isEqualTo("000fff10");
        assertThat(Core.unhex("000fff10")).containsExactly(bytes);
        assertThat(Core.unhex("")).isEmpty();
        assertThat(Core.utf8("中")).hasSize(3);
    }

    @Test
    void lengthAndBlankChecks() {
        Core.checkLen("a".repeat(200), 200, "备注");
        Core.checkLen(null, 5, "字段");
        assertThatThrownBy(() -> Core.checkLen("a".repeat(201), 200, "备注"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(1004))
                .hasMessage("备注长度不能超过 200 字符");
        Core.requireLen("abc", 3, "字段");
        assertThatThrownBy(() -> Core.requireLen("abcd", 3, "字段"))
                .isInstanceOf(ApiException.class);

        assertThat(Core.isBlank(null)).isTrue();
        assertThat(Core.isBlank("")).isTrue();
        assertThat(Core.isBlank("   ")).isTrue();
        assertThat(Core.isBlank("a")).isFalse();
    }

    @Test
    void lowerAndJsonStringAndStringList() {
        assertThat(Core.lower("AbC")).isEqualTo("abc");
        assertThat(Core.lower(null)).isNull();
        assertThat(Core.jsonString("a\"b")).isEqualTo("\"a\\\"b\"");
        assertThat(Core.jsonString(null)).isEqualTo("null");

        assertThat(Core.stringList(Arrays.asList("a", 1, null))).containsExactly("a", "1");
        assertThat(Core.stringList("not-a-list")).isEmpty();
        assertThat(Core.stringList(List.of())).isEmpty();
        assertThat(Core.stringList(null)).isEmpty();
    }
}
