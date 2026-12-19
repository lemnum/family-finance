package io.github.lemnum.finance.application.port;

/**
 * 短信通道端口。验证码由 {@code AuthService} 自己生成、哈希落库并校验，通道只负责送达。
 *
 * <p>实现由基础设施层按运行时配置选择（本地 {@code log} 只打日志 / 线上 {@code aliyun}
 * 走阿里云号码认证服务短信认证）。调用发生在业务事务之外，失败不抛异常，由调用方记账、作废验证码。
 */
public interface SmsSender {

    /** 当前通道标识，写入 {@code sms_send_log.provider}。 */
    String provider();

    /**
     * 发送登录/绑定验证码。
     *
     * @param validSeconds 验证码有效秒数（模板文案里的分钟数按它向下取整）
     * @return 成功带服务商消息号；失败带服务商错误码（或 {@code EXCEPTION}）
     */
    Result sendCode(String phone, String code, int validSeconds);

    record Result(boolean success, String messageId, String errorCode) {
        public static Result ok(String messageId) {
            return new Result(true, messageId, null);
        }

        public static Result fail(String errorCode) {
            return new Result(false, null, errorCode);
        }
    }
}
