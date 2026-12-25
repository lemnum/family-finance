package io.github.lemnum.finance.application.port;

/** 账单文件读取失败（损坏 / 密码错误 / 格式不支持）；由用例层转成 1032 提示。 */
public class BillReadException extends RuntimeException {
    public BillReadException(String message) {
        super(message);
    }

    public BillReadException(String message, Throwable cause) {
        super(message, cause);
    }
}
