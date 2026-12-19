package io.github.lemnum.finance.application.domain;

/**
 * 业务异常：携带契约错误码（1xxx–9xxx）与可直接展示的中文消息。
 * HTTP 状态码由 {@link #httpStatus()} 按千位段映射。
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
        int seg = code / 1000;
        return switch (seg) {
            case 1 -> 400;
            case 2 -> 401;
            case 3 -> 403;
            case 4 -> 404;
            case 5 -> 409;
            case 6 -> 429;
            case 9 -> code == 9002 || code == 9003 ? 502 : (code == 9004 ? 503 : 500);
            default -> 500;
        };
    }

    public static ApiException of(int code, String message) {
        return new ApiException(code, message);
    }
}
