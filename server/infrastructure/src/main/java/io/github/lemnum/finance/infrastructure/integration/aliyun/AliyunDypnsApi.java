package io.github.lemnum.finance.infrastructure.integration.aliyun;

import io.github.lemnum.finance.application.domain.JsonUtil;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 阿里云号码认证服务（Dypnsapi）最小客户端（对齐 daily 的 {@code AliyunDypnsApi}）：
 * 公共参数 + HMAC-SHA1 签名 + POST 表单。只用到 {@code SendSmsVerifyCode} 一个接口，
 * 手写比引整套 SDK 少依赖冲突。
 *
 * <p>三个容易签错的点：
 * <ol>
 *   <li>参数按 key 字典序排列，Value 先按 RFC3986 编码，拼出的 canonical query 再整体编码一次；</li>
 *   <li>空格编码为 {@code %20} 而非 {@code +}，{@code *} 编成 {@code %2A}，{@code ~} 不编码；</li>
 *   <li>签名密钥是 {@code AccessKeySecret + "&"}（末尾的 & 不能漏）。</li>
 * </ol>
 *
 * <p>业务错误也是 HTTP 200，成败看响应 JSON 的 {@code Code=OK} 且 {@code Success=true}。
 */
public class AliyunDypnsApi {
    private static final Logger log = LoggerFactory.getLogger(AliyunDypnsApi.class);

    public static final String ENDPOINT = "dypnsapi.aliyuncs.com";
    static final String API_VERSION = "2017-05-25";
    static final String SIGNATURE_METHOD = "HMAC-SHA1";
    static final String SIGNATURE_VERSION = "1.0";

    private final HttpClient http;
    private final String accessKeyId;
    private final String accessKeySecret;
    private final String endpoint;

    public AliyunDypnsApi(String accessKeyId, String accessKeySecret) {
        this(accessKeyId, accessKeySecret, ENDPOINT);
    }

    public AliyunDypnsApi(String accessKeyId, String accessKeySecret, String endpoint) {
        this(accessKeyId, accessKeySecret, endpoint, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build());
    }

    AliyunDypnsApi(String accessKeyId, String accessKeySecret, String endpoint, HttpClient http) {
        this.accessKeyId = accessKeyId;
        this.accessKeySecret = accessKeySecret;
        this.endpoint = endpoint;
        this.http = http;
    }

    /** 解析后的响应；不抛异常，调用方按 success/code 决定处理。 */
    public record Result(boolean success, String code, String message, String requestId) {}

    /** 发送短信验证码（验证码由调用方生成，阿里云只负责送达）。 */
    public Result sendSmsVerifyCode(String phone, String signName, String templateCode,
                                    String templateParam, int validSeconds, Duration timeout) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("Action", "SendSmsVerifyCode");
        params.put("Format", "JSON");
        params.put("Version", API_VERSION);
        params.put("SignatureMethod", SIGNATURE_METHOD);
        params.put("SignatureVersion", SIGNATURE_VERSION);
        params.put("SignatureNonce", java.util.UUID.randomUUID().toString());
        params.put("Timestamp", java.time.Instant.now()
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
                .toString());
        params.put("AccessKeyId", accessKeyId);
        params.put("PhoneNumber", phone);
        params.put("SignName", signName);
        params.put("TemplateCode", templateCode);
        params.put("TemplateParam", templateParam);
        params.put("ValidTime", Integer.toString(validSeconds));

        String canonical = canonicalQuery(params);
        String stringToSign = "POST&" + percentEncode("/") + "&" + percentEncode(canonical);
        String signature = hmacSha1Base64(accessKeySecret + "&", stringToSign);
        String body = canonical + "&Signature=" + percentEncode(signature);

        HttpRequest request = HttpRequest.newBuilder(URI.create("https://" + endpoint + "/"))
                .timeout(timeout)
                .header("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();

        long startNanos = System.nanoTime();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            throw new IllegalStateException("SendSmsVerifyCode 调用失败（网络）：" + ex.getMessage(), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("SendSmsVerifyCode 调用被中断", ex);
        }
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        if (response.statusCode() != 200) {
            throw new IllegalStateException("SendSmsVerifyCode 返回 HTTP " + response.statusCode()
                    + "，耗时 " + elapsedMs + "ms");
        }
        log.debug("SendSmsVerifyCode 完成，耗时 {}ms", elapsedMs);
        return parse(response.body());
    }

    /** 按 key 字典序拼 canonical query（签名与请求体共用）。 */
    static String canonicalQuery(Map<String, String> params) {
        Map<String, String> sorted = new TreeMap<>(params);
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(percentEncode(e.getKey())).append('=').append(percentEncode(e.getValue()));
        }
        return sb.toString();
    }

    /** RFC3986 百分号编码（不是表单编码：空格 %20、* 要编、~ 不编）。 */
    static String percentEncode(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == '~') {
                out.append((char) c);
            } else {
                out.append('%').append(String.format("%02X", c));
            }
        }
        return out.toString();
    }

    static String hmacSha1Base64(String key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            return Base64.getEncoder().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException | java.security.InvalidKeyException ex) {
            throw new IllegalStateException("HMAC-SHA1 不可用", ex);
        }
    }

    Result parse(String raw) {
        Map<String, Object> root;
        try {
            root = JsonUtil.parseMap(raw);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("SendSmsVerifyCode 响应不是合法 JSON：" + truncate(raw), ex);
        }
        if (root == null) {
            throw new IllegalStateException("SendSmsVerifyCode 响应为空");
        }
        String code = str(root.get("Code"));
        String message = str(root.get("Message"));
        String requestId = "";
        Object model = root.get("Model");
        if (model instanceof Map<?, ?> m && m.get("RequestId") != null) {
            requestId = String.valueOf(m.get("RequestId"));
        }
        if (requestId.isEmpty() && root.get("RequestId") != null) {
            requestId = String.valueOf(root.get("RequestId"));
        }
        boolean success = "OK".equalsIgnoreCase(code) && Boolean.TRUE.equals(root.get("Success"));
        return new Result(success, code, message, requestId);
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String truncate(String raw) {
        return raw == null ? "null" : raw.length() <= 200 ? raw : raw.substring(0, 200) + "...";
    }
}
