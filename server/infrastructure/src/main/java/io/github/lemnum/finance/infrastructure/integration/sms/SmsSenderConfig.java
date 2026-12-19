package io.github.lemnum.finance.infrastructure.integration.sms;

import io.github.lemnum.finance.application.port.SmsSender;
import io.github.lemnum.finance.infrastructure.integration.aliyun.AliyunDypnsApi;
import io.github.lemnum.finance.infrastructure.integration.aliyun.AliyunSmsSender;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * 短信通道的运行时选择（对齐 daily 的 {@code SmsPortConfig}）：启动时读 {@code sms.provider}
 * （环境变量 {@code SMS_PROVIDER}），默认 {@code log} 只打日志；配成 {@code aliyun} 走真实短信。
 *
 * <p>密钥与签名沿用 daily 同一套环境变量（见 {@code docs/dev/sms.md}）。签名名有中文时用
 * {@code ALIYUN_SMS_SIGN_NAME_B64}（UTF-8 的 base64），避免不同环境编码差异导致签名不存在。
 */
@Configuration(proxyBeanMethods = false)
public class SmsSenderConfig {

    @Bean
    public SmsSender smsSender(Environment env) {
        String provider = env.getProperty("sms.provider", "log").trim();
        int ttl = Integer.parseInt(env.getProperty("sms.code-ttl-seconds", "300").trim());
        if (!"aliyun".equalsIgnoreCase(provider)) {
            return new LogSmsSender();
        }
        String b64 = env.getProperty("sms.aliyun.sign-name-b64", "").trim();
        String signName = b64.isEmpty()
                ? env.getProperty("sms.aliyun.sign-name", "")
                : new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8);
        return new AliyunSmsSender(
                env.getProperty("sms.aliyun.access-key-id", ""),
                env.getProperty("sms.aliyun.access-key-secret", ""),
                env.getProperty("sms.aliyun.endpoint", AliyunDypnsApi.ENDPOINT),
                signName,
                env.getProperty("sms.aliyun.template-code", ""),
                Long.parseLong(env.getProperty("sms.aliyun.timeout-ms", "3000").trim()));
    }
}
