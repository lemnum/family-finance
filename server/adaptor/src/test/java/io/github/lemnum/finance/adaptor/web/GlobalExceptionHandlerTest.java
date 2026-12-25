package io.github.lemnum.finance.adaptor.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lemnum.finance.application.domain.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void apiExceptionMapsStatusFromCodeSegment() {
        ResponseEntity<ApiResponse<Void>> resp = handler.handleApi(ApiException.of(3007, "仅创建者可操作"));
        assertThat(resp.getStatusCode().value()).isEqualTo(403);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().code()).isEqualTo(3007);
        assertThat(resp.getBody().message()).isEqualTo("仅创建者可操作");
        assertThat(resp.getBody().data()).isNull();

        ResponseEntity<ApiResponse<Void>> unavailable = handler.handleApi(ApiException.of(9003, "短信通道不可用"));
        assertThat(unavailable.getStatusCode().value()).isEqualTo(502);
        assertThat(unavailable.getBody().code()).isEqualTo(9003);
    }

    @Test
    void badRequestExceptionsNormalizeTo1001() {
        ResponseEntity<ApiResponse<Void>> resp =
                handler.handleBadRequest(new MissingServletRequestParameterException("periodType", "String"));
        assertThat(resp.getStatusCode().value()).isEqualTo(400);
        assertThat(resp.getBody().code()).isEqualTo(1001);
        assertThat(resp.getBody().message()).isEqualTo("参数缺失或格式错误");
        assertThat(resp.getBody().data()).isNull();
    }

    @Test
    void unexpectedExceptionBecomesInternalError() {
        ResponseEntity<ApiResponse<Void>> resp = handler.handleOther(new IllegalStateException("boom"));
        assertThat(resp.getStatusCode().value()).isEqualTo(500);
        assertThat(resp.getBody().code()).isEqualTo(9001);
        assertThat(resp.getBody().message()).isEqualTo("服务内部错误");
    }
}
