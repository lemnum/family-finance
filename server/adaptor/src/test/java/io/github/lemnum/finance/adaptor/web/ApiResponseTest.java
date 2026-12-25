package io.github.lemnum.finance.adaptor.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lemnum.finance.common.api.ErrorCodes;
import org.junit.jupiter.api.Test;

class ApiResponseTest {

    @Test
    void okWrapsDataWithZeroCode() {
        ApiResponse<String> resp = ApiResponse.ok("data");
        assertThat(resp.code()).isZero();
        assertThat(resp.message()).isEqualTo("ok");
        assertThat(resp.data()).isEqualTo("data");
        assertThat(ErrorCodes.OK).isZero();
    }

    @Test
    void okWithoutDataHasNullData() {
        ApiResponse<Void> resp = ApiResponse.ok();
        assertThat(resp.code()).isZero();
        assertThat(resp.message()).isEqualTo("ok");
        assertThat(resp.data()).isNull();
    }

    @Test
    void errorCarriesCodeAndMessageWithNullData() {
        ApiResponse<Void> resp = ApiResponse.error(2001, "未登录");
        assertThat(resp.code()).isEqualTo(2001);
        assertThat(resp.message()).isEqualTo("未登录");
        assertThat(resp.data()).isNull();
    }
}
