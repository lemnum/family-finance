package io.github.lemnum.finance.application.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ApiExceptionTest {

    @Test
    void carriesCodeAndMessage() {
        ApiException e = ApiException.of(1001, "参数缺失");
        assertThat(e.code()).isEqualTo(1001);
        assertThat(e.getMessage()).isEqualTo("参数缺失");
    }

    @Test
    void httpStatusFollowsThousandSegmentContract() {
        assertThat(ApiException.of(1001, "x").httpStatus()).isEqualTo(400);
        assertThat(ApiException.of(1999, "x").httpStatus()).isEqualTo(400);
        assertThat(ApiException.of(2001, "x").httpStatus()).isEqualTo(401);
        assertThat(ApiException.of(3006, "x").httpStatus()).isEqualTo(403);
        assertThat(ApiException.of(4001, "x").httpStatus()).isEqualTo(404);
        assertThat(ApiException.of(5001, "x").httpStatus()).isEqualTo(409);
        assertThat(ApiException.of(6004, "x").httpStatus()).isEqualTo(429);
        assertThat(ApiException.of(9001, "x").httpStatus()).isEqualTo(500);
        assertThat(ApiException.of(9002, "x").httpStatus()).isEqualTo(502);
        assertThat(ApiException.of(9003, "x").httpStatus()).isEqualTo(502);
        assertThat(ApiException.of(9004, "x").httpStatus()).isEqualTo(503);
        assertThat(ApiException.of(0, "x").httpStatus()).isEqualTo(200);
        assertThat(ApiException.of(7000, "x").httpStatus()).isEqualTo(500);
    }
}
