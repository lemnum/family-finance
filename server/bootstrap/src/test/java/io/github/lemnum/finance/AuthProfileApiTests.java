package io.github.lemnum.finance;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.JsonUtil;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** HTTP acceptance tests for auth.md endpoints: public paths, SMS login chain, /me profile, ledger invites. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AuthProfileApiTests extends ApiTestSupport {

    @Test
    void healthAndCaptchaArePublicAndUnwrapped() {
        var health = send("GET", "/api/health", null, null);
        assertThat(health.statusCode()).isEqualTo(200);
        Map<String, Object> h = JsonUtil.parseMap(health.body());
        assertThat(h.get("status")).isEqualTo("UP");
        assertThat(h).doesNotContainKey("code");

        Map<String, Object> c = okMap("GET", "/api/auth/captcha", null, null);
        assertThat(str(c.get("captchaId"))).isNotBlank();
        assertThat(str(c.get("image"))).startsWith("data:image/svg+xml;base64,");
        assertThat(num(c.get("expiresInSec"))).isEqualTo(300);

        fail("GET", "/api/me", null, null, 401, 2001);
    }

    @Test
    void smsSendAndLoginOverHttp() {
        AdminSession admin = createAdmin("authadm1");
        Registered reg = registerUser(admin.token(), "auth-sms-user");
        String phone = "13900000021";
        long now = System.currentTimeMillis();
        jdbc.update("INSERT INTO sys_user_identity(id, user_id, provider, identifier, credential, allow_login, verified, verified_at, created_at) "
                        + "VALUES (?,?, 'phone', ?, NULL, 1, 1, ?, ?)",
                "id_phone_" + phone, reg.userId(), phone, now, now);

        Map<String, Object> silent = okMap("POST", "/api/auth/login/silent",
                body("code", "dev:auth-sms-ticket"), null);
        assertThat(silent.get("needInvite")).isEqualTo(true);
        String ticket = str(silent.get("ticket"));

        Map<String, Object> captcha = captchaPair();
        Map<String, Object> sendBody = body("phone", phone, "scene", "login", "ticket", ticket,
                "captchaId", captcha.get("captchaId"), "captchaCode", captcha.get("captchaCode"));
        Map<String, Object> sent = okMap("POST", "/api/auth/sms/send", sendBody, null);
        assertThat(sent.get("sent")).isEqualTo(true);
        assertThat(num(sent.get("expiresInSec"))).isEqualTo(300);
        assertThat(num(sent.get("resendAfterSec"))).isEqualTo(60);

        // same phone within 60s is throttled
        fail("POST", "/api/auth/sms/send", sendBody, null, 429, 6001);

        jdbc.update("UPDATE sms_code SET code_hash=? WHERE phone=? AND used_at IS NULL", Core.sha256Hex("123456"), phone);
        Map<String, Object> login = okMap("POST", "/api/auth/login/sms",
                body("phone", phone, "code", "123456", "ticket", ticket, "bindWechat", false), null);
        assertThat(str(login.get("token"))).isNotBlank();
        assertThat(login.get("isNewUser")).isEqualTo(false);
        assertThat(str(map(login.get("me")).get("id"))).isEqualTo(reg.userId());

        // 登录成功后票据会话关闭，重复提交同一 ticket 已不可用
        fail("POST", "/api/auth/login/sms",
                body("phone", phone, "code", "123456", "ticket", ticket, "bindWechat", false), null, 401, 2006);
    }

    @Test
    void profileRenamePasswordAndPrefs() {
        AdminSession admin = createAdmin("authadm2");
        Registered reg = registerUser(admin.token(), "auth-profile-user");
        String token = reg.token();

        Map<String, Object> me = okMap("GET", "/api/me", null, token);
        assertThat(str(me.get("id"))).isEqualTo(reg.userId());
        assertThat(str(me.get("username"))).isEqualTo(reg.username());
        assertThat(me.get("hasPassword")).isEqualTo(false);
        assertThat(map(me.get("prefs")).get("openReversalChainOnTap")).isEqualTo(false);
        assertThat(values(me.get("roles"))).contains("ROLE_NORMAL");

        Map<String, Object> patched = okMap("PATCH", "/api/me", body("nickname", "小新"), token);
        assertThat(str(patched.get("nickname"))).isEqualTo("小新");
        fail("PATCH", "/api/me", body("nickname", "x".repeat(21)), token, 400, 1004);
        fail("PATCH", "/api/me", body(), token, 400, 1001);

        Map<String, Object> renamed = okMap("PATCH", "/api/me", body("username", "api_renamed_u1"), token);
        assertThat(str(renamed.get("username"))).isEqualTo("api_renamed_u1");
        fail("PATCH", "/api/me", body("username", "api_renamed_u2"), token, 400, 1017);

        Registered reg2 = registerUser(admin.token(), "auth-profile-reserved");
        fail("PATCH", "/api/me", body("username", "admin"), reg2.token(), 400, 1017);
        fail("PATCH", "/api/me", body("username", "1badname"), reg2.token(), 400, 1017);

        okEmpty("PUT", "/api/me/password", body("newPassword", "Passw0rd1"), token);
        assertThat(okMap("GET", "/api/me", null, token).get("hasPassword")).isEqualTo(true);
        fail("PUT", "/api/me/password", body("oldPassword", "wrong-pass1", "newPassword", "Passw0rd2"), token, 401, 2004);
        fail("PUT", "/api/me/password", body("oldPassword", "Passw0rd1", "newPassword", "Passw0rd1"), token, 400, 1017);
        fail("PUT", "/api/me/password", body("oldPassword", "Passw0rd1", "newPassword", "short"), token, 400, 1017);
        okEmpty("PUT", "/api/me/password", body("oldPassword", "Passw0rd1", "newPassword", "Passw0rd2"), token);

        Map<String, Object> relogin = okMap("POST", "/api/auth/login/password",
                body("username", "api_renamed_u1", "password", "Passw0rd2"), null);
        assertThat(str(relogin.get("token"))).isNotBlank();

        Map<String, Object> prefs = okMap("PUT", "/api/me/prefs", body("openReversalChainOnTap", true), token);
        assertThat(prefs.get("openReversalChainOnTap")).isEqualTo(true);
        assertThat(map(okMap("GET", "/api/me", null, token).get("prefs")).get("openReversalChainOnTap")).isEqualTo(true);
        fail("PUT", "/api/me/prefs", body(), token, 400, 1001);
    }

    @Test
    void ledgerInviteListingAndAcceptanceOverHttp() {
        AdminSession admin = createAdmin("authadm3");
        Registered invitee = registerUser(admin.token(), "auth-invitee");
        String lid = createLedger(admin.token(), "邀请验收之家", null);
        Map<String, Object> invite = okMap("POST", "/api/ledgers/" + lid + "/invites",
                body("inviteeType", "username", "inviteeValue", invitee.username(),
                        "presetRoleCode", "auditor", "ttlHours", 24), admin.token());
        List<Map<String, Object>> mine = okList("GET", "/api/me/ledger-invites", null, invitee.token());
        assertThat(mine).anyMatch(i -> str(invite.get("id")).equals(str(i.get("id"))));
        Map<String, Object> accepted = okMap("POST", "/api/me/ledger-invites/" + invite.get("id") + "/accept",
                null, invitee.token());
        assertThat(str(map(accepted.get("member")).get("roleCode"))).isEqualTo("auditor");
        assertThat(str(map(accepted.get("ledger")).get("id"))).isEqualTo(lid);
    }
}
