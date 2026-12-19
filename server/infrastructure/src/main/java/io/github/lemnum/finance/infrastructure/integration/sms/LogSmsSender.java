package io.github.lemnum.finance.infrastructure.integration.sms;

import io.github.lemnum.finance.application.port.SmsSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 本地开发通道：不发真短信，把验证码打进日志（仅本地/测试用，线上必须切 aliyun）。
 */
public class LogSmsSender implements SmsSender {
    private static final Logger log = LoggerFactory.getLogger(LogSmsSender.class);

    @Override
    public String provider() {
        return "log";
    }

    @Override
    public Result sendCode(String phone, String code, int validSeconds) {
        int minutes = Math.max(1, validSeconds / 60);
        log.info("[SMS-LOG] phone={} code={} ({} 分钟内有效)", maskPhone(phone), code, minutes);
        return Result.ok(null);
    }

    private static String maskPhone(String phone) {
        return phone == null || phone.length() < 7 ? "***"
                : phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }
}
