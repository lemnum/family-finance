package io.github.lemnum.finance.application.domain;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** 密码哈希（PBKDF2-HMAC-SHA256）与无状态 HMAC token。 */
public final class Security {
    private Security() {}

    private static final int ITERATIONS = 210000;
    private static final int KEY_BITS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();
    /** 用户名不存在时陪跑一次校验，防止时序枚举。 */
    private static final String DUMMY_CREDENTIAL = hashPassword("dummy-password-1a");

    public static String hashPassword(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return "pbkdf2$" + ITERATIONS + "$" + Core.hex(salt) + "$" + Core.hex(pbkdf2(password, salt, ITERATIONS));
    }

    public static boolean verifyPassword(String password, String credential) {
        if (password == null || credential == null) return false;
        try {
            String[] parts = credential.split("\\$");
            if (parts.length != 4 || !"pbkdf2".equals(parts[0])) return false;
            int iter = Integer.parseInt(parts[1]);
            byte[] salt = Core.unhex(parts[2]);
            byte[] expected = Core.unhex(parts[3]);
            byte[] actual = pbkdf2(password, salt, iter);
            return java.security.MessageDigest.isEqual(expected, actual);
        } catch (Exception e) {
            return false;
        }
    }

    public static void dummyVerify(String password) {
        verifyPassword(password == null ? "" : password, DUMMY_CREDENTIAL);
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- 无状态 token：base64url(payloadJson).base64url(hmacSha256) ----

    private static byte[] secret() {
        String env = System.getenv("AUTH_TOKEN_SECRET");
        if (env == null || env.isBlank()) env = System.getProperty("finance.auth.secret");
        if (env == null || env.isBlank()) {
            // 未配置时使用进程级随机密钥（重启后旧 token 失效）
            env = PROCESS_SECRET;
        }
        return env.getBytes(StandardCharsets.UTF_8);
    }

    private static final String PROCESS_SECRET = Core.sha256Hex("boot-" + System.nanoTime() + "-" + RANDOM.nextLong());

    public static String signToken(String userId, int tokenVersion, long ttlMillis) {
        long exp = System.currentTimeMillis() + ttlMillis;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("uid", userId);
        payload.put("tv", tokenVersion);
        payload.put("exp", exp);
        String body = Base64.getUrlEncoder().withoutPadding().encodeToString(Core.utf8(JsonUtil.stringify(payload)));
        String sig = hmac(body);
        return body + "." + sig;
    }

    public static TokenPayload verifyToken(String token) {
        if (token == null || token.isBlank()) throw ApiException.of(2001, "未登录或登录凭证无效");
        int dot = token.indexOf('.');
        if (dot <= 0 || dot != token.lastIndexOf('.')) throw ApiException.of(2001, "未登录或登录凭证无效");
        String body = token.substring(0, dot);
        String sig = token.substring(dot + 1);
        String expected = hmac(body);
        if (!java.security.MessageDigest.isEqual(Core.utf8(expected), Core.utf8(sig))) {
            throw ApiException.of(2001, "未登录或登录凭证无效");
        }
        try {
            String json = new String(Base64.getUrlDecoder().decode(body), StandardCharsets.UTF_8);
            Map<String, Object> m = JsonUtil.parseMap(json);
            String uid = String.valueOf(m.get("uid"));
            int tv = ((Number) m.get("tv")).intValue();
            long exp = ((Number) m.get("exp")).longValue();
            if (System.currentTimeMillis() >= exp) throw ApiException.of(2002, "登录已过期，请重新登录");
            return new TokenPayload(uid, tv);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.of(2001, "未登录或登录凭证无效");
        }
    }

    private static String hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret(), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(Core.utf8(data)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public record TokenPayload(String userId, int tokenVersion) {}
}
