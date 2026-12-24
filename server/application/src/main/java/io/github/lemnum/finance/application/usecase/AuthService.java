package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Body;
import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.domain.Security;
import io.github.lemnum.finance.application.port.SmsSender;
import io.github.lemnum.finance.application.port.SqlGateway;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 登录 / 验证码 / 邀请码兑换 / 当前用户。 */
@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final long TOKEN_TTL = 7L * 24 * 3600 * 1000;
    private static final Pattern PHONE = Pattern.compile("^1[3-9]\\d{9}$");
    private static final Pattern USERNAME = Pattern.compile("^[a-z][a-z0-9_]{3,19}$");
    private static final Pattern INVITE = Pattern.compile("^[23456789ABCDEFGHJKMNPQRSTUVWXYZ]{8}$");
    private static final List<String> RESERVED = List.of("admin", "support", "official", "root", "system");
    private static final String NO_PHONE_INVITE_MESSAGE = "这个手机号还没有被邀请，请联系管理员";

    /** 密码登录节流：按用户名 5 次 / 5 分钟，按 IP 20 次 / 1 小时；只记失败，成功清空用户名计数。 */
    private static final int USER_MAX_FAIL = 5;
    private static final long USER_WINDOW_MS = 5 * 60_000L;
    private static final int IP_MAX_FAIL = 20;
    private static final long IP_WINDOW_MS = 60 * 60_000L;
    private static final int THROTTLE_MAX_ENTRIES = 20_000;

    private final SqlGateway db;
    private final AccessService access;
    private final SmsSender sms;

    private final Map<String, CaptchaEntry> captchaStore = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> passwordFailures = new ConcurrentHashMap<>();

    public AuthService(SqlGateway db, AccessService access, SmsSender sms) {
        this.db = db;
        this.access = access;
        this.sms = sms;
    }

    private record CaptchaEntry(String code, long expireAt) {}

    private String config(String key, String def) {
        String v = db.str("SELECT config_value FROM system_config WHERE config_key=?", key);
        return v == null ? def : v;
    }

    private boolean regOpen() {
        return "true".equalsIgnoreCase(config("registration_open", "false"));
    }

    // ---------------- 图形验证码 ----------------

    public Map<String, Object> captcha() {
        String chars = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 4; i++) code.append(chars.charAt((int) (Math.random() * chars.length())));
        String id = Core.ulid();
        captchaStore.put(id, new CaptchaEntry(code.toString(), Core.now() + 300_000));
        captchaStore.entrySet().removeIf(e -> e.getValue().expireAt < Core.now());
        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"120\" height=\"44\"><rect width=\"120\" height=\"44\" fill=\"#f4f6fb\"/>"
                + "<text x=\"16\" y=\"31\" font-size=\"26\" font-family=\"monospace\" fill=\"#222\" letter-spacing=\"4\">"
                + code + "</text></svg>";
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("captchaId", id);
        out.put("image", "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(Core.utf8(svg)));
        out.put("expiresInSec", 300);
        return out;
    }

    /**
     * 校验图形验证码：5 分钟内有效，输错一次即作废（防同一张图被反复试）；
     * 校验通过后保留到过期，同一张图可重复用于重发短信（前端不再自动换图，只有手点图片才刷新）。
     */
    private void verifyCaptcha(String captchaId, String captchaCode) {
        if (captchaId == null || captchaCode == null) throw ApiException.of(2007, "图形验证码错误或已过期");
        CaptchaEntry e = captchaStore.get(captchaId);
        if (e == null || e.expireAt < Core.now() || !e.code.equalsIgnoreCase(captchaCode.trim())) {
            captchaStore.remove(captchaId);
            throw ApiException.of(2007, "图形验证码错误或已过期");
        }
    }

    // ---------------- 身份 / 票据辅助 ----------------

    private Map<String, Object> findIdentity(String provider, String identifier) {
        return db.queryOne(
                "SELECT * FROM sys_user_identity WHERE provider=? AND identifier=? AND deleted_seq=0", provider, identifier);
    }

    private void addIdentity(String userId, String provider, String identifier, long now) {
        db.update("INSERT INTO sys_user_identity(id, user_id, provider, identifier, allow_login, verified, verified_at, created_at) "
                        + "VALUES (?,?,?,?,1,1,?,?)",
                Core.ulid(), userId, provider, identifier, now, now);
    }

    private void retireIdentity(String id, long now) {
        db.update("UPDATE sys_user_identity SET deleted_seq=deleted_seq+1, deleted_at=? WHERE id=? AND deleted_seq=0", now, id);
    }

    private int currentVersion(String userId) {
        return Rows.integer(db.queryOne("SELECT token_version FROM sys_user WHERE id=?", userId), "token_version", 0);
    }

    /** 取有效且未消费的登录票据；缺失 / 过期 / 已用统一 2006。 */
    private Map<String, Object> requireTicket(String ticket) {
        if (ticket == null || ticket.isBlank()) throw ApiException.of(2006, "登录已超时，请重新进入小程序");
        Map<String, Object> session = db.queryOne(
                "SELECT * FROM login_session WHERE ticket=? AND consumed_at IS NULL", ticket);
        if (session == null || Rows.lng(session, "expire_at", 0) < Core.now()) {
            throw ApiException.of(2006, "登录已超时，请重新进入小程序");
        }
        return session;
    }

    private void closeSession(Map<String, Object> session, String userId, String phone) {
        db.update("UPDATE login_session SET consumed_at=?, stage='done', user_id=?, phone=COALESCE(?, phone) WHERE id=?",
                Core.now(), userId, phone, Rows.str(session, "id"));
    }

    /** 这个手机号是否有一条可用的 phone 渠道注册邀请（未过期、未用完、未撤销）。 */
    private boolean hasUsablePhoneInvite(String phone) {
        return db.count(
                "SELECT COUNT(*) FROM registration_invite WHERE channel='phone' AND target_value=? AND status='pending' "
                        + "AND deleted_seq=0 AND expire_at>? AND used_count<max_uses", phone, Core.now()) > 0;
    }

    /**
     * 登录顺带把当前微信绑到账号上（换绑语义）。
     *
     * 与 baby-growth 对齐：
     * - 当前微信已绑在别的账号 → 5013（整次登录失败，提示取消勾选后再登录）；
     * - 退役该账号旧的 miniapp / wechat_union 凭证，再写入新凭证；
     * - token_version + 1 踢掉旧微信；返回新版本号用于签发本次 token。
     */
    private int replaceWechatAtLogin(String userId, Map<String, Object> session) {
        long now = Core.now();
        String identifier = Rows.str(session, "appid") + "_" + Rows.str(session, "openid");
        String unionid = Rows.str(session, "unionid");
        if (unionid != null && unionid.isBlank()) unionid = null;

        Map<String, Object> target = findIdentity("miniapp", identifier);
        if (target != null && !userId.equals(Rows.str(target, "user_id"))) {
            throw ApiException.of(5013, "这个微信已经绑定了其他账号");
        }
        boolean sameMiniapp = target != null;
        boolean sameUnion = false;
        if (unionid != null) {
            Map<String, Object> union = findIdentity("wechat_union", unionid);
            if (union != null && !userId.equals(Rows.str(union, "user_id"))) {
                throw ApiException.of(5013, "这个微信已经绑定了其他账号");
            }
            sameUnion = union != null;
        }
        if (sameMiniapp && (unionid == null || sameUnion)) {
            return currentVersion(userId);
        }
        for (Map<String, Object> row : db.query(
                "SELECT * FROM sys_user_identity WHERE user_id=? AND provider='miniapp' AND deleted_seq=0", userId)) {
            if (!identifier.equals(Rows.str(row, "identifier"))) retireIdentity(Rows.str(row, "id"), now);
        }
        for (Map<String, Object> row : db.query(
                "SELECT * FROM sys_user_identity WHERE user_id=? AND provider='wechat_union' AND deleted_seq=0", userId)) {
            if (unionid == null || !unionid.equals(Rows.str(row, "identifier"))) retireIdentity(Rows.str(row, "id"), now);
        }
        if (!sameMiniapp) addIdentity(userId, "miniapp", identifier, now);
        if (unionid != null && !sameUnion) addIdentity(userId, "wechat_union", unionid, now);
        db.update("UPDATE sys_user SET token_version=token_version+1 WHERE id=?", userId);
        return currentVersion(userId);
    }

    // ---------------- 密码登录节流 ----------------

    private void throttleCheck(String username, String ip) {
        long now = Core.now();
        assertUnderLimit("u:" + username, now, USER_MAX_FAIL, USER_WINDOW_MS, "密码错误次数过多，请 5 分钟后再试");
        if (ip != null && !ip.isBlank()) {
            assertUnderLimit("ip:" + ip, now, IP_MAX_FAIL, IP_WINDOW_MS, "当前网络登录尝试过多，请稍后再试");
        }
    }

    private void assertUnderLimit(String key, long now, int max, long windowMs, String message) {
        Deque<Long> hits = passwordFailures.get(key);
        if (hits == null) return;
        synchronized (hits) {
            while (!hits.isEmpty() && hits.peekFirst() < now - windowMs) hits.pollFirst();
            if (hits.size() >= max) {
                long waitMs = hits.peekFirst() + windowMs - now;
                throw ApiException.of(6004, message + "（约 " + Math.max(1, (waitMs + 59_999) / 60_000) + " 分钟）");
            }
        }
    }

    private void throttleFailure(String username, String ip) {
        long now = Core.now();
        recordFailure("u:" + username, now, USER_WINDOW_MS);
        if (ip != null && !ip.isBlank()) recordFailure("ip:" + ip, now, IP_WINDOW_MS);
        if (passwordFailures.size() > THROTTLE_MAX_ENTRIES) {
            passwordFailures.entrySet().removeIf(e -> {
                Deque<Long> hits = e.getValue();
                synchronized (hits) {
                    while (!hits.isEmpty() && hits.peekFirst() < now - IP_WINDOW_MS) hits.pollFirst();
                    return hits.isEmpty();
                }
            });
        }
    }

    private void recordFailure(String key, long now, long windowMs) {
        Deque<Long> hits = passwordFailures.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (hits) {
            while (!hits.isEmpty() && hits.peekFirst() < now - windowMs) hits.pollFirst();
            hits.addLast(now);
        }
    }

    private void throttleSuccess(String username) {
        passwordFailures.remove("u:" + username);
    }

    // ---------------- 短信 ----------------

    public Map<String, Object> smsSend(Map<String, Object> raw, String ip) {
        Body b = Body.of(raw);
        String phone = b.optStr("phone");
        String scene = b.optStr("scene");
        String ticket = b.optStr("ticket");
        if (scene == null) scene = "login";
        if (!List.of("login", "bind").contains(scene)) throw ApiException.of(1005, "scene 非法");
        verifyCaptcha(b.optStr("captchaId"), b.optStr("captchaCode"));
        requireTicket(ticket);
        if (phone == null || !PHONE.matcher(phone).matches()) throw ApiException.of(1017, "手机号格式不正确");

        Map<String, Object> phoneIdentity = db.queryOne(
                "SELECT i.*, u.status AS user_status FROM sys_user_identity i JOIN sys_user u ON u.id=i.user_id "
                        + "WHERE i.provider='phone' AND i.identifier=? AND i.deleted_seq=0", phone);
        if (phoneIdentity != null) {
            if (!Rows.bool(phoneIdentity, "allow_login")) throw ApiException.of(3004, "该手机号登录已停用，请联系管理员");
            if ("disabled".equals(Rows.str(phoneIdentity, "user_status"))) {
                throw ApiException.of(3005, "账号已注销或已停用，无法登录");
            }
        } else if (!regOpen() && !hasUsablePhoneInvite(phone)) {
            // 手机号是邀请的载体而非自助注册开关：没被邀请的号连验证码都不发（省短信、防骚扰）
            throw ApiException.of(3003, NO_PHONE_INVITE_MESSAGE);
        }

        long now = Core.now();
        int interval = Integer.parseInt(config("sms_interval_seconds", "60"));
        int perPhone = Integer.parseInt(config("sms_daily_per_phone", "5"));
        int perIp = Integer.parseInt(config("sms_hourly_per_ip", "10"));
        int dailyTotal = Integer.parseInt(config("sms_daily_total_alert", "500"));
        // 四道频控只认成功送达的发送记录（fail 只留痕不占额度，通道故障时允许用户稍后重试）
        Map<String, Object> last = db.queryOne(
                "SELECT created_at FROM sms_send_log WHERE phone=? AND result='ok' ORDER BY created_at DESC LIMIT 1", phone);
        if (last != null && now - Rows.lng(last, "created_at", 0) < interval * 1000L) {
            throw ApiException.of(6001, "短信发送过于频繁，" + interval + " 秒后再试");
        }
        if (db.count("SELECT COUNT(*) FROM sms_send_log WHERE phone=? AND result='ok' AND created_at>?", phone, now - 86400_000L) >= perPhone) {
            throw ApiException.of(6002, "该手机号今日获取验证码次数已达上限");
        }
        if (ip != null && db.count("SELECT COUNT(*) FROM sms_send_log WHERE request_ip=? AND result='ok' AND created_at>?", ip, now - 3600_000L) >= perIp) {
            throw ApiException.of(6003, "当前网络短信请求过多，请稍后再试");
        }
        if (db.count("SELECT COUNT(*) FROM sms_send_log WHERE result='ok' AND created_at>?", now - 86400_000L) >= dailyTotal) {
            throw ApiException.of(6005, "短信服务今日已达上限");
        }

        // 生成 6 位验证码并落哈希；短信通道在事务外调用（本方法无事务，两条写入各自提交）
        String code = String.format("%06d", new java.security.SecureRandom().nextInt(1_000_000));
        String codeId = Core.ulid();
        int validSeconds = 300;
        db.update("INSERT INTO sms_code(id, phone, scene, code_hash, ticket, expire_at, verify_fail_count, used_at, request_ip, created_at) "
                        + "VALUES (?,?,?,?,?,?,0,NULL,?,?)",
                codeId, phone, scene, Core.sha256Hex(code), ticket, now + validSeconds * 1000L, ip, now);

        SmsSender.Result sent = sms.sendCode(phone, code, validSeconds);
        if (!sent.success()) {
            // 通道故障：验证码立即作废，记一条 fail 日志（不占频控额度），返回 502/9003
            db.update("UPDATE sms_code SET used_at=? WHERE id=?", Core.now(), codeId);
            db.update("INSERT INTO sms_send_log(id, phone, scene, provider, result, provider_msg_id, error_code, request_ip, created_at) "
                            + "VALUES (?,?,?,?,'fail',?,?,?,?)",
                    Core.ulid(), phone, scene, sms.provider(), sent.messageId(), sent.errorCode(), ip, Core.now());
            throw ApiException.of(9003, "短信服务异常，请稍后重试");
        }
        db.update("INSERT INTO sms_send_log(id, phone, scene, provider, result, provider_msg_id, error_code, request_ip, created_at) "
                        + "VALUES (?,?,?,?,'ok',?,NULL,?,?)",
                Core.ulid(), phone, scene, sms.provider(), sent.messageId(), ip, Core.now());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sent", true);
        out.put("expiresInSec", validSeconds);
        out.put("resendAfterSec", interval);
        return out;
    }

    private String resolveOpenidAndLogin(String code) {
        // 返回 "appid|openid|unionid"
        String appid = System.getenv("WX_APPID");
        String secret = System.getenv("WX_SECRET");
        if (appid == null || secret == null || appid.isBlank() || secret.isBlank()) {
            if (code != null && code.startsWith("dev:")) {
                return "devapp|" + code.substring(4) + "|";
            }
            throw ApiException.of(9002, "微信登录服务异常");
        }
        try {
            String url = "https://api.weixin.qq.com/sns/jscode2session?appid=" + enc(appid)
                    + "&secret=" + enc(secret) + "&js_code=" + enc(code) + "&grant_type=authorization_code";
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).GET().build();
            HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) throw ApiException.of(9002, "微信登录服务异常");
            Map<String, Object> m = io.github.lemnum.finance.application.domain.JsonUtil.parseMap(resp.body());
            if (m == null || m.get("openid") == null) throw ApiException.of(9002, "微信登录服务异常");
            String unionid = m.get("unionid") == null ? "" : String.valueOf(m.get("unionid"));
            return appid + "|" + m.get("openid") + "|" + unionid;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.of(9002, "微信登录服务异常");
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    // ---------------- 登录 ----------------

    @Transactional
    public Map<String, Object> loginSilent(Map<String, Object> raw) {
        Body b = Body.of(raw);
        String code = b.optStr("code");
        if (code == null || code.isBlank()) throw ApiException.of(1001, "code 不能为空");
        String[] parts = resolveOpenidAndLogin(code).split("\\|", -1);
        String appid = parts[0], openid = parts[1];
        String unionid = parts.length > 2 && !parts[2].isBlank() ? parts[2] : null;
        String identifier = appid + "_" + openid;

        Map<String, Object> identity = findIdentity("miniapp", identifier);
        if (identity != null) {
            String userId = Rows.str(identity, "user_id");
            if (!Rows.bool(identity, "allow_login")) throw ApiException.of(3004, "该登录方式已停用");
            return finishSilentLogin(userId, unionid);
        }
        if (unionid != null) {
            Map<String, Object> unionIdentity = findIdentity("wechat_union", unionid);
            if (unionIdentity != null) {
                String userId = Rows.str(unionIdentity, "user_id");
                addIdentity(userId, "miniapp", identifier, Core.now());
                return finishSilentLogin(userId, unionid);
            }
        }
        if (regOpen()) {
            String userId = createUser("self", null, null);
            addIdentity(userId, "miniapp", identifier, Core.now());
            if (unionid != null) addIdentity(userId, "wechat_union", unionid, Core.now());
            return issueLogin(userId);
        }
        // 静默登录永远不建号：只给 ticket，等用户凭邀请码或被邀请的手机号进入
        String ticket = Core.ulid();
        db.update("INSERT INTO login_session(id, ticket, appid, openid, unionid, stage, created_at, expire_at) VALUES (?,?,?,?,?,'created',?,?)",
                Core.ulid(), ticket, appid, openid, unionid, Core.now(), Core.now() + 600_000);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("needPhone", true);
        out.put("needInvite", true);
        out.put("ticket", ticket);
        return out;
    }

    private Map<String, Object> finishSilentLogin(String userId, String unionid) {
        Map<String, Object> user = db.queryOne("SELECT * FROM sys_user WHERE id=? AND deleted_seq=0", userId);
        if (user == null) throw ApiException.of(3003, "账号未开通，请联系管理员");
        if ("disabled".equals(Rows.str(user, "status"))) throw ApiException.of(3005, "账号已注销或已停用，无法登录");
        if (unionid != null) {
            Map<String, Object> ui = db.queryOne(
                    "SELECT * FROM sys_user_identity WHERE user_id=? AND provider='wechat_union' AND deleted_seq=0", userId);
            if (ui == null) {
                addIdentity(userId, "wechat_union", unionid, Core.now());
            } else if (!unionid.equals(Rows.str(ui, "identifier"))) {
                throw ApiException.of(3002, "该微信已绑定其他账号");
            }
        }
        if ("pending".equals(Rows.str(user, "status"))) activateUser(userId);
        return issueLogin(userId);
    }

    @Transactional
    public Map<String, Object> loginSms(Map<String, Object> raw) {
        Body b = Body.of(raw);
        String phone = b.optStr("phone");
        String code = b.optStr("code");
        String ticket = b.optStr("ticket");
        Boolean bindWechat = b.optBool("bindWechat");
        if (phone == null || !PHONE.matcher(phone).matches()) throw ApiException.of(1017, "手机号格式不正确");
        if (code == null || code.isBlank()) throw ApiException.of(1001, "验证码不能为空");
        Map<String, Object> session = requireTicket(ticket);

        Map<String, Object> sms = db.queryOne(
                "SELECT * FROM sms_code WHERE phone=? AND scene='login' ORDER BY created_at DESC LIMIT 1", phone);
        if (sms == null || Rows.lng(sms, "used_at") != null || Rows.lng(sms, "expire_at", 0) < Core.now()) {
            throw ApiException.of(2005, "验证码已过期，请重新获取");
        }
        if (!Core.sha256Hex(code.trim()).equals(Rows.str(sms, "code_hash"))) {
            int fails = Rows.integer(sms, "verify_fail_count", 0) + 1;
            db.update("UPDATE sms_code SET verify_fail_count=?, used_at=? WHERE id=?",
                    fails, fails >= 5 ? Core.now() : null, Rows.str(sms, "id"));
            throw ApiException.of(2005, fails >= 5 ? "验证码错误次数过多，请重新获取" : "验证码不正确");
        }
        int updated = db.update("UPDATE sms_code SET used_at=? WHERE id=? AND used_at IS NULL", Core.now(), Rows.str(sms, "id"));
        if (updated == 0) throw ApiException.of(5001, "验证码已被使用，请重新获取");

        boolean bind = bindWechat == null || bindWechat;
        String miniappIdentifier = Rows.str(session, "appid") + "_" + Rows.str(session, "openid");
        String unionid = Rows.str(session, "unionid");
        if (unionid != null && unionid.isBlank()) unionid = null;

        Map<String, Object> phoneIdentity = db.queryOne(
                "SELECT * FROM sys_user_identity WHERE provider='phone' AND identifier=? AND deleted_seq=0", phone);
        Map<String, Object> out;
        if (phoneIdentity != null) {
            if (!Rows.bool(phoneIdentity, "allow_login")) throw ApiException.of(3004, "该手机号登录已停用，请联系管理员");
            String userId = Rows.str(phoneIdentity, "user_id");
            Map<String, Object> user = db.queryOne("SELECT * FROM sys_user WHERE id=? AND deleted_seq=0", userId);
            if (user == null) throw ApiException.of(3003, "账号未开通，请联系管理员");
            if ("disabled".equals(Rows.str(user, "status"))) throw ApiException.of(3005, "账号已注销或已停用，无法登录");
            if (bind) replaceWechatAtLogin(userId, session);
            if ("pending".equals(Rows.str(user, "status"))) activateUser(userId);
            closeSession(session, userId, phone);
            out = issueLogin(userId);
            out.put("isNewUser", false);
            return out;
        }

        boolean open = regOpen();
        Map<String, Object> invite = db.queryOne(
                "SELECT * FROM registration_invite WHERE channel='phone' AND target_value=? AND status='pending' AND deleted_seq=0 "
                        + "AND expire_at>? AND used_count<max_uses ORDER BY expire_at ASC LIMIT 1", phone, Core.now());
        if (invite == null && !open) throw ApiException.of(3003, NO_PHONE_INVITE_MESSAGE);
        // 新号注册要求当前微信尚未绑定任何账号：否则会把新号并到别人的微信上
        if (findIdentity("miniapp", miniappIdentifier) != null
                || (unionid != null && findIdentity("wechat_union", unionid) != null)) {
            throw ApiException.of(3006, "这个微信已经绑定了别的账号，请用原来的账号打开");
        }
        if (invite != null) {
            int c = db.update("UPDATE registration_invite SET used_count=used_count+1 WHERE id=? AND status='pending' AND used_count<max_uses",
                    Rows.str(invite, "id"));
            if (c == 0) throw ApiException.of(5003, "这个手机号的邀请刚被用掉了，请联系管理员重新邀请");
        }
        String userId = createUser(invite != null ? "invite" : "self", null, null);
        addIdentity(userId, "phone", phone, Core.now());
        addIdentity(userId, "miniapp", miniappIdentifier, Core.now());
        if (unionid != null) addIdentity(userId, "wechat_union", unionid, Core.now());
        if (invite != null) {
            db.update("INSERT INTO registration_invite_use(id, invite_id, user_id, used_at) VALUES (?,?,?,?)",
                    Core.ulid(), Rows.str(invite, "id"), userId, Core.now());
        }
        closeSession(session, userId, phone);
        out = issueLogin(userId);
        out.put("isNewUser", true);
        return out;
    }

    @Transactional
    public Map<String, Object> loginPassword(Map<String, Object> raw, String ip) {
        Body b = Body.of(raw);
        String username = b.optStr("username");
        String password = b.optStr("password");
        String ticket = b.optStr("ticket");
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw ApiException.of(1001, "用户名和密码不能为空");
        }
        username = username.trim().toLowerCase();
        long now = Core.now();
        throttleCheck(username, ip);
        Map<String, Object> user = db.queryOne("SELECT * FROM sys_user WHERE username=? AND deleted_seq=0", username);
        if (user == null) {
            Security.dummyVerify(password);
            throttleFailure(username, ip);
            throw ApiException.of(2004, "用户名或密码错误");
        }
        String userId = Rows.str(user, "id");
        Map<String, Object> cred = db.queryOne(
                "SELECT * FROM sys_user_identity WHERE user_id=? AND provider='password' AND deleted_seq=0", userId);
        if (cred == null || Rows.str(cred, "credential") == null) {
            Security.dummyVerify(password);
            throttleFailure(username, ip);
            throw ApiException.of(2004, "用户名或密码错误");
        }
        if (!Security.verifyPassword(password, Rows.str(cred, "credential"))) {
            throttleFailure(username, ip);
            throw ApiException.of(2004, "用户名或密码错误");
        }
        if (!Rows.bool(cred, "allow_login")) throw ApiException.of(3004, "该账号的密码登录已停用，请联系管理员");
        if ("disabled".equals(Rows.str(user, "status"))) throw ApiException.of(3005, "账号已注销或已停用，无法登录");
        throttleSuccess(username);
        if (ticket != null && !ticket.isBlank()) {
            // 密码校验通过后才绑定当前微信（换绑语义；撞号 5013 整次失败）
            replaceWechatAtLogin(userId, requireTicket(ticket));
        }
        if ("pending".equals(Rows.str(user, "status"))) activateUser(userId);
        db.update("UPDATE sys_user_identity SET last_login_at=? WHERE id=?", now, Rows.str(cred, "id"));
        return issueLogin(userId);
    }

    @Transactional
    public Map<String, Object> redeemInvite(Map<String, Object> raw) {
        Body b = Body.of(raw);
        String code = b.optStr("code");
        String ticket = b.optStr("ticket");
        Map<String, Object> session = requireTicket(ticket);
        if (code == null || !INVITE.matcher(code.trim().toUpperCase()).matches()) {
            throw ApiException.of(1017, "邀请码格式不正确");
        }
        code = code.trim().toUpperCase();
        String miniappIdentifier = Rows.str(session, "appid") + "_" + Rows.str(session, "openid");
        // 这个微信已经有账号（重复提交 / 重试）：直接登录，不再占邀请名额
        Map<String, Object> existing = findIdentity("miniapp", miniappIdentifier);
        if (existing != null) {
            return finishSilentLogin(Rows.str(existing, "user_id"), Rows.str(session, "unionid"));
        }
        Map<String, Object> invite = db.queryOne(
                "SELECT * FROM registration_invite WHERE code=? AND channel='code' AND deleted_seq=0", code);
        if (invite == null || !"pending".equals(Rows.str(invite, "status"))
                || Rows.lng(invite, "expire_at", 0) <= Core.now()
                || Rows.lng(invite, "used_count", 0) >= Rows.lng(invite, "max_uses", 0)) {
            throw ApiException.of(5010, "注册邀请已失效、已撤销或名额已用完");
        }
        String unionid = Rows.str(session, "unionid");
        if (unionid != null && unionid.isBlank()) unionid = null;
        if (unionid != null && findIdentity("wechat_union", unionid) != null) {
            throw ApiException.of(3006, "这个微信已经绑定了别的账号，请用原来的账号打开");
        }
        String userId = createUser("invite", null, null);
        int c = db.update("UPDATE registration_invite SET used_count=used_count+1 WHERE id=? AND status='pending' AND used_count<max_uses",
                Rows.str(invite, "id"));
        if (c == 0) throw ApiException.of(5003, "注册邀请已被使用");
        db.update("INSERT INTO registration_invite_use(id, invite_id, user_id, used_at) VALUES (?,?,?,?)",
                Core.ulid(), Rows.str(invite, "id"), userId, Core.now());
        addIdentity(userId, "miniapp", miniappIdentifier, Core.now());
        if (unionid != null) addIdentity(userId, "wechat_union", unionid, Core.now());
        closeSession(session, userId, null);
        return issueLogin(userId);
    }

    private String createUser(String source, String username, String phoneIdentity) {
        String uname = username;
        if (uname == null) {
            for (int i = 0; i < 3; i++) {
                String candidate = "user_" + String.format("%08d", new java.security.SecureRandom().nextInt(100_000_000));
                if (db.count("SELECT COUNT(*) FROM sys_user WHERE username=? AND deleted_seq=0", candidate) == 0) {
                    uname = candidate;
                    break;
                }
            }
            if (uname == null) uname = "user_" + Core.randomPassword().replaceAll("[^0-9]", "0").substring(0, 8);
        }
        String id = Core.ulid();
        long now = Core.now();
        db.update("INSERT INTO sys_user(id, username, nickname, status, register_source, registered_at, activated_at) VALUES (?,?,?,?,?,?,?)",
                id, uname, "", "active", source, now, now);
        db.update("INSERT INTO sys_user_role(id, user_id, role_id, granted_at) VALUES (?,?,?,?)",
                Core.ulid(), id, "role_normal", now);
        return id;
    }

    public void activateUser(String userId) {
        db.update("UPDATE sys_user SET status='active', activated_at=COALESCE(activated_at, ?) WHERE id=?", Core.now(), userId);
    }

    private Map<String, Object> issueLogin(String userId) {
        Map<String, Object> user = db.queryOne("SELECT * FROM sys_user WHERE id=?", userId);
        long now = Core.now();
        db.update("UPDATE sys_user SET last_login_at=? WHERE id=?", now, userId);
        String token = Security.signToken(userId, Rows.integer(user, "token_version", 0), TOKEN_TTL);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("token", token);
        out.put("me", access.meView(userId));
        return out;
    }

    // ---------------- 当前用户 ----------------

    public Map<String, Object> me(String userId) {
        return access.meView(userId);
    }

    @Transactional
    public Map<String, Object> patchMe(String userId, Map<String, Object> raw) {
        Body b = Body.of(raw);
        if (b.isEmpty()) throw ApiException.of(1001, "至少修改一项");
        Map<String, Object> user = access.requireUser(userId);
        if (b.has("nickname")) {
            String nickname = b.optStr("nickname");
            if (nickname == null) nickname = "";
            if (nickname.length() > 20) throw ApiException.of(1004, "昵称不能超过 20 字符");
            db.update("UPDATE sys_user SET nickname=?, last_login_at=last_login_at WHERE id=?", nickname.trim(), userId);
        }
        if (b.has("username") && b.get("username") != null) {
            String username = String.valueOf(b.get("username")).toLowerCase();
            if (!USERNAME.matcher(username).matches()) throw ApiException.of(1017, "用户名格式不正确");
            if (RESERVED.contains(username)) throw ApiException.of(1017, "该用户名为保留字");
            if (Rows.integer(user, "username_change_count", 0) >= 1) throw ApiException.of(1017, "用户名仅可自助修改一次");
            long taken = db.count("SELECT COUNT(*) FROM sys_user WHERE username=? AND deleted_seq=0 AND id<>?", username, userId);
            if (taken > 0) throw ApiException.of(5011, "用户名已被占用");
            db.update("UPDATE sys_user SET username=?, username_change_count=username_change_count+1 WHERE id=?", username, userId);
        }
        return access.meView(userId);
    }

    @Transactional
    public void putPassword(String userId, Map<String, Object> raw) {
        Body b = Body.of(raw);
        String oldPassword = b.optStr("oldPassword");
        String newPassword = b.optStr("newPassword");
        if (newPassword == null) throw ApiException.of(1001, "新密码不能为空");
        if (newPassword.length() < 8 || newPassword.length() > 64
                || !newPassword.matches(".*[A-Za-z].*") || !newPassword.matches(".*\\d.*")) {
            throw ApiException.of(1017, "新密码须为 8–64 位且包含字母与数字");
        }
        Map<String, Object> cred = db.queryOne(
                "SELECT * FROM sys_user_identity WHERE user_id=? AND provider='password' AND deleted_seq=0", userId);
        if (cred != null) {
            if (oldPassword == null || !Security.verifyPassword(oldPassword, Rows.str(cred, "credential"))) {
                throw ApiException.of(2004, "原密码错误");
            }
            if (Security.verifyPassword(newPassword, Rows.str(cred, "credential"))) {
                throw ApiException.of(1017, "新密码不能与原密码相同");
            }
            if (newPassword.equals(oldPassword)) throw ApiException.of(1017, "新密码不能与原密码相同");
            db.update("UPDATE sys_user_identity SET credential=?, allow_login=1, verified=1, verified_at=COALESCE(verified_at, ?) WHERE id=?",
                    Security.hashPassword(newPassword), Core.now(), Rows.str(cred, "id"));
        } else {
            db.update("INSERT INTO sys_user_identity(id, user_id, provider, identifier, credential, allow_login, verified, verified_at, created_at) "
                            + "VALUES (?,?,?,?,?,1,1,?,?)",
                    Core.ulid(), userId, "password", userId, Security.hashPassword(newPassword), Core.now(), Core.now());
        }
    }

    @Transactional
    public Map<String, Object> putPrefs(String userId, Map<String, Object> raw) {
        Body b = Body.of(raw);
        Boolean val = b.optBool("openReversalChainOnTap");
        if (val == null) throw ApiException.of(1001, "openReversalChainOnTap 不能为空");
        Map<String, Object> existing = db.queryOne("SELECT * FROM user_pref WHERE user_id=?", userId);
        if (existing == null) {
            db.update("INSERT INTO user_pref(user_id, open_reversal_chain_on_tap, updated_at) VALUES (?,?,?)",
                    userId, val ? 1 : 0, Core.now());
        } else {
            db.update("UPDATE user_pref SET open_reversal_chain_on_tap=?, updated_at=? WHERE user_id=?",
                    val ? 1 : 0, Core.now(), userId);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("openReversalChainOnTap", val);
        return out;
    }
}
