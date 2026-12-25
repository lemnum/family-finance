package io.github.lemnum.finance.application.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SecurityTest {

    @Test
    void passwordHashFormatAndVerification() {
        String hash = Security.hashPassword("Passw0rd!");
        assertThat(hash).startsWith("pbkdf2$210000$");
        assertThat(hash.split("\\$")).hasSize(4);
        assertThat(Security.verifyPassword("Passw0rd!", hash)).isTrue();
        assertThat(Security.verifyPassword("Passw0rd", hash)).isFalse();
        assertThat(Security.verifyPassword(null, hash)).isFalse();
        assertThat(Security.verifyPassword("Passw0rd!", null)).isFalse();

        // 同一密码两次哈希盐不同
        assertThat(Security.hashPassword("Passw0rd!")).isNotEqualTo(hash);

        // 任何畸形凭证都只返回 false，不抛异常
        assertThat(Security.verifyPassword("x", "not-a-hash")).isFalse();
        assertThat(Security.verifyPassword("x", "bcrypt$1$aa$bb")).isFalse();
        assertThat(Security.verifyPassword("x", "pbkdf2$notanint$00$00")).isFalse();
        assertThat(Security.verifyPassword("x", "pbkdf2$1$zz$00")).isFalse();
        assertThat(Security.verifyPassword("x", "pbkdf2$1$00$zz")).isFalse();
        assertThat(Security.verifyPassword("x", "pbkdf2$1$00")).isFalse();
    }

    @Test
    void dummyVerifyNeverThrows() {
        assertThatCode(() -> Security.dummyVerify("anything")).doesNotThrowAnyException();
        assertThatCode(() -> Security.dummyVerify(null)).doesNotThrowAnyException();
    }

    @Test
    void tokenRoundTripAndPayload() {
        String token = Security.signToken("user-1", 3, 60_000L);
        assertThat(token.split("\\.")).hasSize(2);
        Security.TokenPayload payload = Security.verifyToken(token);
        assertThat(payload.userId()).isEqualTo("user-1");
        assertThat(payload.tokenVersion()).isEqualTo(3);
    }

    @Test
    void tokenRejectsMalformedTamperedAndExpired() {
        assertThatThrownBy(() -> Security.verifyToken(null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(2001));
        assertThatThrownBy(() -> Security.verifyToken(""))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(2001));
        assertThatThrownBy(() -> Security.verifyToken("no-dot"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(2001));
        assertThatThrownBy(() -> Security.verifyToken("a.b.c"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(2001));

        String token = Security.signToken("user-1", 1, 60_000L);
        String[] parts = token.split("\\.");
        String tamperedBody = (parts[0].charAt(0) == 'A' ? "B" : "A") + parts[0].substring(1);
        assertThatThrownBy(() -> Security.verifyToken(tamperedBody + "." + parts[1]))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(2001));
        assertThatThrownBy(() -> Security.verifyToken(parts[0] + ".AAAA"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(2001));

        String expired = Security.signToken("user-1", 1, -1_000L);
        assertThatThrownBy(() -> Security.verifyToken(expired))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(2002));
    }
}
