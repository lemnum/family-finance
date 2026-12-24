package io.github.lemnum.finance.application.domain;

import io.github.lemnum.finance.common.api.ErrorCodes;

/**
 * 业务异常：携带契约错误码（1xxx–9xxx，目录见 {@link ErrorCodes}）与可直接展示的中文消息。
 * HTTP 状态码由 {@code ErrorCodes.httpStatus(code)} 按千位段映射，全端同一份口径。
 */
public class ApiException extends RuntimeException {
    private final int code;

    public ApiException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int code() {
        return code;
    }

    public int httpStatus() {
        return ErrorCodes.httpStatus(code);
    }

    public static ApiException of(int code, String message) {
        return new ApiException(code, message);
    }
}
