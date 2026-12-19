package io.github.lemnum.finance.infrastructure.integration.aliyun;

import io.github.lemnum.finance.application.port.SmsSender;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 阿里云号码认证服务（短信认证）通道，配置口径与 daily 保持一致：
 * {@code SMS_PROVIDER=aliyun} + {@code ALIYUN_SMS_ACCESS_KEY_ID / ACCESS_KEY_SECRET /
 * SIGN_NAME(_B64) / TEMPLATE_CODE}。
 *
 * <p>验证码闭环仍在本项目：生成、哈希落库、失败次数与一次性消费都在 {@code AuthService}，
 * 这里只把具体验证码作为模板变量送达（{@code {"code":"123456","min":"5"}}）。
 * 签名与模板来自阿里云控制台「号码认证服务 → 短信认证参数配置」的系统赠送项，两者必须配套。
 */
public class AliyunSmsSender implements SmsSender {
    private static final Logger log = LoggerFactory.getLogger(AliyunSmsSender.class);

    private final AliyunDypnsApi api;
    private final String signName;
    private final String templateCode;
    private final Duration timeout;

    public AliyunSmsSender(String accessKeyId, String accessKeySecret, String endpoint,
                           String signName, String templateCode, long timeoutMs) {
        if (isBlank(accessKeyId) || isBlank(accessKeySecret)
                || isBlank(signName) || isBlank(templateCode)) {
            throw new IllegalStateException(
                    "SMS_PROVIDER=aliyun 时必须配置 ALIYUN_SMS_ACCESS_KEY_ID / "
                            + "ALIYUN_SMS_ACCESS_KEY_SECRET / ALIYUN_SMS_SIGN_NAME(_B64) / "
                            + "ALIYUN_SMS_TEMPLATE_CODE");
        }
        this.api = new AliyunDypnsApi(accessKeyId, accessKeySecret, endpoint);
        this.signName = signName;
        this.templateCode = templateCode;
        this.timeout = Duration.ofMillis(timeoutMs);
        log.info("短信接入阿里云短信认证：sign={} template={} 密钥={}", signName, templateCode, mask(accessKeyId));
    }

    @Override
    public String provider() {
        return "aliyun";
    }

    @Override
    public Result sendCode(String phone, String code, int validSeconds) {
        int minutes = Math.max(1, validSeconds / 60);
        String templateParam = "{\"code\":\"" + code + "\",\"min\":\"" + minutes + "\"}";
        try {
            AliyunDypnsApi.Result result = api.sendSmsVerifyCode(
                    phone, signName, templateCode, templateParam, validSeconds, timeout);
            if (result.success()) {
                log.debug("阿里云短信已提交 phone={} requestId={}", maskPhone(phone), result.requestId());
                return Result.ok(result.requestId());
            }
            log.warn("阿里云短信发送失败 phone={} code={} message={} requestId={}{}",
                    maskPhone(phone), result.code(), result.message(), result.requestId(), hint(result.code()));
            return new Result(false, result.requestId(), result.code());
        } catch (RuntimeException ex) {
            log.warn("阿里云短信调用异常 phone={}：{}", maskPhone(phone), ex.getMessage());
            return Result.fail("EXCEPTION");
        }
    }

    /** 把错误码翻成“该去做什么”（与 daily 同表）。 */
    static String hint(String code) {
        if (code == null) return "";
        return switch (code) {
            case "InvalidAccessKeyId", "SignatureNotMatch", "SignatureNonce" ->
                    "（密钥无效或签名不匹配：核对 ALIYUN_SMS_ACCESS_KEY_ID / ACCESS_KEY_SECRET 与本机时钟）";
            case "Forbidden", "NoPermission", "AccessDenied" ->
                    "（RAM 子用户没有 dypns:SendSmsVerifyCode 权限：附加 AliyunDypnsFullAccess）";
            case "FUNCTION_NOT_OPENED" ->
                    "（未开通短信认证：号码认证服务控制台开启「短信认证」，不是「短信服务」）";
            case "MOBILE_NUMBER_ILLEGAL" -> "（手机号格式不合法，仅支持中国大陆 86 号段）";
            case "BUSINESS_LIMIT_CONTROL" -> "（触发阿里云侧频控：同号码发送过快或当日次数超限）";
            case "INVALID_PARAMETERS" -> "（参数不合法：核对赠送签名名与模板 Code 是否配套）";
            default -> "";
        };
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String maskPhone(String phone) {
        return phone == null || phone.length() < 7 ? "***"
                : phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    private static String mask(String value) {
        return value == null || value.length() <= 6 ? "***" : value.substring(0, 6) + "***";
    }
}
