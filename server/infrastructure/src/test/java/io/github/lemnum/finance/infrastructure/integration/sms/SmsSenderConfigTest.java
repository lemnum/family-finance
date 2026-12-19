package io.github.lemnum.finance.infrastructure.integration.sms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.lemnum.finance.application.port.SmsSender;
import io.github.lemnum.finance.infrastructure.integration.aliyun.AliyunSmsSender;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class SmsSenderConfigTest {

    private final SmsSenderConfig config = new SmsSenderConfig();

    @Test
    void 默认走本地日志通道() {
        SmsSender sender = config.smsSender(new MockEnvironment());
        assertInstanceOf(LogSmsSender.class, sender);
        assertEquals("log", sender.provider());
    }

    @Test
    void aliyun缺少密钥时启动即失败() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("sms.provider", "aliyun")
                .withProperty("sms.aliyun.access-key-id", "");
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> config.smsSender(env));
        assertEquals(true, ex.getMessage().contains("ALIYUN_SMS_ACCESS_KEY_ID"));
    }

    @Test
    void aliyun配置齐全时创建真实通道且支持base64签名() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("sms.provider", "aliyun")
                .withProperty("sms.aliyun.access-key-id", "test-key-id")
                .withProperty("sms.aliyun.access-key-secret", "test-secret")
                .withProperty("sms.aliyun.sign-name-b64", "5oGS5Yib6IGU5LyX")
                .withProperty("sms.aliyun.template-code", "100001");
        SmsSender sender = config.smsSender(env);
        assertInstanceOf(AliyunSmsSender.class, sender);
        assertEquals("aliyun", sender.provider());
    }
}
