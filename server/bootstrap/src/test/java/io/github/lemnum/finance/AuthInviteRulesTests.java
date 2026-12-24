package io.github.lemnum.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.Security;
import io.github.lemnum.finance.application.usecase.AdminService;
import io.github.lemnum.finance.application.usecase.AuthService;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 登录 / 注册邀请规则与限制（对齐 baby-growth）：
 * 未受邀手机号不发码、手机号邀请可被管理员创建并使用、邀请码兑换必须带票据、
 * 微信换绑撞号 5013 / 新号微信已占用 3006、密码登录失败限流 6004。
 */
@SpringBootTest
@ActiveProfiles("test")
class AuthInviteRulesTests {

    @Autowired
    private AuthService auth;
    @Autowired
    private AdminService adminService;
    @Autowired
    private JdbcTemplate jdbc;

    private static Map<String, Object> body(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private String token() {
        return String.valueOf(auth.loginSilent(Map.of("code", "dev:" + System.nanoTime())).get("ticket"));
    }

    private String ticketFor(String openid) {
        return String.valueOf(auth.loginSilent(Map.of("code", "dev:" + openid)).get("ticket"));
    }

    private Map<String, Object> insertSmsCode(String phone, String code) {
        long now = System.currentTimeMillis();
        jdbc.update("UPDATE sms_code SET used_at=? WHERE phone=? AND used_at IS NULL", now, phone);
        String id = Core.ulid();
        jdbc.update("INSERT INTO sms_code(id, phone, scene, code_hash, ticket, expire_at, verify_fail_count, used_at, request_ip, created_at) "
                        + "VALUES (?,?,?,?,?,?,0,NULL,?,?)",
                id, phone, "login", Core.sha256Hex(code), null, now + 300_000, "127.0.0.1", now);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("code", code);
        return m;
    }

    /** 生成一组图形验证码，返回 {captchaId, captchaCode}。 */
    private Map<String, Object> captchaPair() {
        Map<String, Object> captcha = auth.captcha();
        String svg = new String(Base64.getDecoder().decode(
                String.valueOf(captcha.get("image")).substring("data:image/svg+xml;base64,".length())),
                StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("<text[^>]*>([^<]+)</text>").matcher(svg);
        assertThat(m.find()).isTrue();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("captchaId", captcha.get("captchaId"));
        out.put("captchaCode", m.group(1));
        return out;
    }

    @BeforeEach
    void setup() {
        jdbc.update("UPDATE system_config SET config_value='false' WHERE config_key='registration_open'");
        jdbc.update("UPDATE system_config SET config_value='code,phone' WHERE config_key='registration_invite_channels'");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE id='u_rule_admin'", Integer.class) == 0) {
            long now = System.currentTimeMillis();
            jdbc.update("INSERT INTO sys_user(id, username, nickname, status, register_source, registered_at, activated_at) "
                    + "VALUES ('u_rule_admin','ruleadmin','规则管理员','active','admin',?,?)", now, now);
            jdbc.update("INSERT INTO sys_user_role(id, user_id, role_id, granted_by_user_id, granted_at) VALUES (?,?,?,?,?)",
                    "ur_rule_admin", "u_rule_admin", "role_admin", null, now);
        }
    }

    @Test
    void 未受邀手机号不发验证码_手机号邀请可创建并完成注册() {
        String phone = "13800001111";
        Map<String, Object> c1 = captchaPair();
        assertThatThrownBy(() -> auth.smsSend(Map.of(
                "phone", phone, "scene", "login", "ticket", token(),
                "captchaId", c1.get("captchaId"), "captchaCode", c1.get("captchaCode")), "127.0.0.1"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(3003));

        Map<String, Object> invite = adminService.createRegInvite("u_rule_admin", body(
                "channel", "phone", "targetValue", phone, "ttlHours", 24, "maxUses", 1));
        assertThat(invite.get("channel")).isEqualTo("phone");
        assertThat(invite.get("usable")).isEqualTo(true);

        String loginTicket = token();
        Map<String, Object> c2 = captchaPair();
        Map<String, Object> sent = auth.smsSend(Map.of(
                "phone", phone, "scene", "login", "ticket", loginTicket,
                "captchaId", c2.get("captchaId"), "captchaCode", c2.get("captchaCode")), "127.0.0.1");
        assertThat(sent.get("sent")).isEqualTo(true);

        Map<String, Object> sms = insertSmsCode(phone, "654321");
        assertThat(sms.get("id")).isNotNull();
        Map<String, Object> login = auth.loginSms(Map.of(
                "phone", phone, "code", "654321", "ticket", loginTicket, "bindWechat", true));
        assertThat(login.get("token")).isNotNull();
        assertThat(login.get("isNewUser")).isEqualTo(true);
        String userId = String.valueOf(((Map<?, ?>) login.get("me")).get("id"));
        assertThat(jdbc.queryForObject("SELECT register_source FROM sys_user WHERE id=?", String.class, userId))
                .isEqualTo("invite");
        Integer phoneRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_user_identity WHERE user_id=? AND provider='phone' AND identifier=? AND deleted_seq=0",
                Integer.class, userId, phone);
        Integer miniappRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_user_identity WHERE user_id=? AND provider='miniapp' AND deleted_seq=0",
                Integer.class, userId);
        assertThat(phoneRows).isEqualTo(1);
        assertThat(miniappRows).isEqualTo(1);
        Integer used = jdbc.queryForObject("SELECT used_count FROM registration_invite WHERE channel='phone' AND target_value=?",
                Integer.class, phone);
        assertThat(used).isEqualTo(1);

        // 同一微信换一个未受邀手机号 → 3003（这个手机号未被邀请）
        String t2 = token();
        Map<String, Object> c3 = captchaPair();
        assertThatThrownBy(() -> auth.smsSend(Map.of(
                "phone", "13800002222", "scene", "login", "ticket", t2,
                "captchaId", c3.get("captchaId"), "captchaCode", c3.get("captchaCode")), "127.0.0.1"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(3003));
    }

    @Test
    void 图形验证码校验通过后可复用_输错一次即作废() {
        String phone1 = "13800005555";
        String phone2 = "13800006666";
        adminService.createRegInvite("u_rule_admin", body(
                "channel", "phone", "targetValue", phone1, "ttlHours", 24, "maxUses", 1));
        adminService.createRegInvite("u_rule_admin", body(
                "channel", "phone", "targetValue", phone2, "ttlHours", 24, "maxUses", 1));
        Map<String, Object> c = captchaPair();

        // 第一次：校验通过并成功发码
        Map<String, Object> sent1 = auth.smsSend(Map.of(
                "phone", phone1, "scene", "login", "ticket", token(),
                "captchaId", c.get("captchaId"), "captchaCode", c.get("captchaCode")), "127.0.0.1");
        assertThat(sent1.get("sent")).isEqualTo(true);

        // 同一张图同一组字符再次使用（换一个号避开短信频控）→ 仍然有效，前端重发不必换图
        Map<String, Object> sent2 = auth.smsSend(Map.of(
                "phone", phone2, "scene", "login", "ticket", token(),
                "captchaId", c.get("captchaId"), "captchaCode", c.get("captchaCode")), "127.0.0.1");
        assertThat(sent2.get("sent")).isEqualTo(true);

        // 输错一次即作废：之后即使拿正确字符也返回 2007（防同一张图被反复试）
        assertThatThrownBy(() -> auth.smsSend(Map.of(
                "phone", phone1, "scene", "login", "ticket", token(),
                "captchaId", c.get("captchaId"), "captchaCode", "ZZZZ"), "127.0.0.1"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(2007));
        assertThatThrownBy(() -> auth.smsSend(Map.of(
                "phone", phone1, "scene", "login", "ticket", token(),
                "captchaId", c.get("captchaId"), "captchaCode", c.get("captchaCode")), "127.0.0.1"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(2007));
    }

    @Test
    void 新号手机号登录时微信已被其他账号占用返回3006() {
        // 已有一个账号绑定了 openid-used
        Map<String, Object> invite = adminService.createRegInvite("u_rule_admin", body(
                "channel", "code", "targetValue", null, "ttlHours", 24, "maxUses", 1));
        auth.redeemInvite(Map.of("code", invite.get("code"), "ticket", ticketFor("openid-used")));

        // 给未注册手机号发手机号邀请，但用 openid-used 的游离票据（先拿到票据再把微信占住）尝试注册
        String phone = "13800003333";
        adminService.createRegInvite("u_rule_admin", body(
                "channel", "phone", "targetValue", phone, "ttlHours", 24, "maxUses", 1));
        String freeTicket = ticketFor("openid-used-ticket");
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO sys_user_identity(id, user_id, provider, identifier, allow_login, verified, verified_at, created_at) "
                + "SELECT ?, id, 'miniapp', ?, 1, 1, ?, ? FROM sys_user WHERE username != 'ruleadmin' LIMIT 1",
                Core.ulid(), "devapp_openid-used-ticket", now, now);
        insertSmsCode(phone, "444444");
        assertThatThrownBy(() -> auth.loginSms(Map.of(
                "phone", phone, "code", "444444", "ticket", freeTicket, "bindWechat", true)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(3006));
    }

    @Test
    void 邀请码兑换必须携带有效票据() {
        Map<String, Object> invite = adminService.createRegInvite("u_rule_admin", body(
                "channel", "code", "targetValue", null, "ttlHours", 24, "maxUses", 1));
        String code = String.valueOf(invite.get("code"));
        assertThatThrownBy(() -> auth.redeemInvite(Map.of("code", code)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(2006));
        Map<String, Object> out = auth.redeemInvite(Map.of("code", code, "ticket", token()));
        assertThat(out.get("token")).isNotNull();
        assertThat(invite.get("usable")).isEqualTo(true);
        assertThat(jdbc.queryForObject("SELECT used_count FROM registration_invite WHERE id=?", Integer.class,
                invite.get("id"))).isEqualTo(1);
    }

    @Test
    void 手机号登录换绑微信撞号返回5013_不勾选可正常登录() {
        String phone = "13800004444";
        // 账号 A：手机号 + 微信 openid-owner
        adminService.createRegInvite("u_rule_admin", body(
                "channel", "phone", "targetValue", phone, "ttlHours", 24, "maxUses", 1));
        String ta = ticketFor("openid-owner");
        insertSmsCode(phone, "111111");
        Map<String, Object> first = auth.loginSms(Map.of(
                "phone", phone, "code", "111111", "ticket", ta, "bindWechat", true));
        assertThat(first.get("token")).isNotNull();
        String userA = String.valueOf(((Map<?, ?>) first.get("me")).get("id"));

        // 账号 C（邀请码注册，绑 openid-c）
        Map<String, Object> inviteC = adminService.createRegInvite("u_rule_admin", body(
                "channel", "code", "targetValue", null, "ttlHours", 24, "maxUses", 1));
        Map<String, Object> regC = auth.redeemInvite(Map.of("code", inviteC.get("code"), "ticket", ticketFor("openid-c")));
        String userC = String.valueOf(((Map<?, ?>) regC.get("me")).get("id"));

        // 再给 C 预先绑上 openid-d（模拟“这个微信已经绑定了其他账号”）
        String openidD = "openid-d";
        String ticketD = ticketFor(openidD);
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO sys_user_identity(id, user_id, provider, identifier, allow_login, verified, verified_at, created_at) "
                + "VALUES (?,?,?,?,1,1,?,?)", Core.ulid(), userC, "miniapp", "devapp_" + openidD, now, now);

        // 用已绑定 C 的微信去登录手机号账号 A 并勾选绑定 → 5013，整次登录失败
        insertSmsCode(phone, "222222");
        assertThatThrownBy(() -> auth.loginSms(Map.of(
                "phone", phone, "code", "222222", "ticket", ticketD, "bindWechat", true)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(5013));

        // 取消勾选绑定：同一张 ticket 仍可用（前面事务已回滚），纯手机号登录成功且不改绑定
        insertSmsCode(phone, "333333");
        Map<String, Object> noBind = auth.loginSms(Map.of(
                "phone", phone, "code", "333333", "ticket", ticketD, "bindWechat", false));
        assertThat(noBind.get("token")).isNotNull();
        assertThat(String.valueOf(((Map<?, ?>) noBind.get("me")).get("id"))).isEqualTo(userA);
        Integer staleBinding = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_user_identity WHERE user_id=? AND provider='miniapp' AND identifier=? AND deleted_seq=0",
                Integer.class, userA, "devapp_" + openidD);
        assertThat(staleBinding).isZero();
    }

    @Test
    void 密码登录失败五次后限流6004() {
        String username = "rulepwd";
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO sys_user(id, username, nickname, status, register_source, registered_at, activated_at) "
                + "VALUES ('u_rule_pwd',?,'限流测试','active','admin',?,?)", username, now, now);
        jdbc.update("INSERT INTO sys_user_identity(id, user_id, provider, identifier, credential, allow_login, verified, verified_at, created_at) "
                + "VALUES ('id_rule_pwd','u_rule_pwd','password','u_rule_pwd',?,1,1,?,?)",
                Security.hashPassword("Passw0rd1"), now, now);
        jdbc.update("INSERT INTO sys_user_role(id, user_id, role_id, granted_by_user_id, granted_at) VALUES (?,?,?,?,?)",
                "ur_rule_pwd", "u_rule_pwd", "role_normal", null, now);

        for (int i = 0; i < 5; i++) {
            final String badAttempt = "bad-attempt-" + i;
            assertThatThrownBy(() -> auth.loginPassword(Map.of("username", username, "password", badAttempt), "10.0.0.9"))
                    .isInstanceOf(ApiException.class)
                    .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(2004));
        }
        assertThatThrownBy(() -> auth.loginPassword(Map.of("username", username, "password", "Passw0rd1"), "10.0.0.9"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(6004));
    }
}
