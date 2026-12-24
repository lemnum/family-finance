package io.github.lemnum.finance;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lemnum.finance.application.usecase.AuthService;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 短信发送流程：图形验证码 → 生成验证码入库 → log 通道发送 → 写 sms_send_log（provider=log, result=ok）。
 */
@SpringBootTest
@ActiveProfiles("test")
class SmsFlowTests {

    @Autowired
    private AuthService auth;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void 本地log通道发送成功并记账() {
        // 先拿票据（此时 registration_open 仍为 false，静默登录只发 ticket）
        String ticket = String.valueOf(auth.loginSilent(Map.of("code", "dev:sms-user-1")).get("ticket"));
        // 放开注册，让未注册手机号也能发登录验证码
        jdbc.update("UPDATE system_config SET config_value='true' WHERE config_key='registration_open'");

        Map<String, Object> captcha = auth.captcha();
        String svg = new String(Base64.getDecoder().decode(
                String.valueOf(captcha.get("image")).substring("data:image/svg+xml;base64,".length())),
                StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("<text[^>]*>([^<]+)</text>").matcher(svg);
        assertThat(m.find()).isTrue();
        String captchaCode = m.group(1);

        String phone = "13900139001";
        Map<String, Object> out = auth.smsSend(Map.of(
                "phone", phone,
                "scene", "login",
                "ticket", ticket,
                "captchaId", String.valueOf(captcha.get("captchaId")),
                "captchaCode", captchaCode), "127.0.0.1");

        assertThat(out.get("sent")).isEqualTo(true);
        assertThat(out.get("expiresInSec")).isEqualTo(300);
        Map<String, Object> logRow = jdbc.queryForMap(
                "SELECT provider, result, provider_msg_id FROM sms_send_log WHERE phone=? ORDER BY created_at DESC LIMIT 1", phone);
        assertThat(logRow.get("provider")).isEqualTo("log");
        assertThat(logRow.get("result")).isEqualTo("ok");
        assertThat(logRow.get("provider_msg_id")).isNull();
        Integer codes = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sms_code WHERE phone=? AND used_at IS NULL AND expire_at > ?", Integer.class,
                phone, System.currentTimeMillis());
        assertThat(codes).isEqualTo(1);
    }
}
