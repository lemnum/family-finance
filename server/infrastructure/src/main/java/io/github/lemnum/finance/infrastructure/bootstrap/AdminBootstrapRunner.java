package io.github.lemnum.finance.infrastructure.bootstrap;

import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.domain.Security;
import io.github.lemnum.finance.application.port.SqlGateway;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 管理员自举（对齐 daily AdminBootstrapRunner）：
 * 1) 无 active 管理员 → 创建 admin（占用则 admin2…admin99）+ 随机密码凭证 + ROLE_ADMIN；
 * 2) 有管理员但缺密码凭证 → 补一个随机密码；
 * 3) 已有管理员且有密码 → 不动作（避免每次重启重置）。
 * 随机密码只在控制台打印一次，不入库明文。
 */
@Component
public class AdminBootstrapRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);
    private final SqlGateway db;

    public AdminBootstrapRunner(SqlGateway db) {
        this.db = db;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<Map<String, Object>> admins = db.query(
                "SELECT DISTINCT u.id, u.username FROM sys_user u "
                        + "JOIN sys_user_role ur ON ur.user_id=u.id AND ur.deleted_seq=0 "
                        + "JOIN sys_role r ON r.id=ur.role_id AND r.role_code='ROLE_ADMIN' AND r.deleted_seq=0 "
                        + "WHERE u.deleted_seq=0 AND u.status='active'");
        if (admins.isEmpty()) {
            String username = null;
            for (int i = 1; i <= 99; i++) {
                String candidate = i == 1 ? "admin" : "admin" + i;
                if (db.count("SELECT COUNT(*) FROM sys_user WHERE username=? AND deleted_seq=0", candidate) == 0) {
                    username = candidate;
                    break;
                }
            }
            if (username == null) throw new IllegalStateException("无法分配管理员用户名");
            String password = Core.randomPassword();
            long now = Core.now();
            String userId = Core.ulid();
            db.update("INSERT INTO sys_user(id, username, nickname, status, register_source, registered_at, activated_at) VALUES (?,?,?,?,?,?,?)",
                    userId, username, "管理员", "active", "admin", now, now);
            db.update("INSERT INTO sys_user_identity(id, user_id, provider, identifier, credential, allow_login, verified, verified_at, created_at) "
                            + "VALUES (?,?,'password',?,?,1,1,?,?)",
                    Core.ulid(), userId, userId, Security.hashPassword(password), now, now);
            db.update("INSERT INTO sys_user_role(id, user_id, role_id, granted_by_user_id, granted_at) VALUES (?,?,?,?,?)",
                    Core.ulid(), userId, "role_admin", null, now);
            db.update("INSERT INTO sys_admin_log(id, operator_user_id, target_type, target_id, action, before_json, after_json, created_at) "
                            + "VALUES (?,?,?,?,?,NULL,?,?)",
                    Core.ulid(), userId, "user", userId, "admin.bootstrap",
                    "{\"username\":\"" + username + "\"}", now);
            log.warn("======================================================================");
            log.warn("已创建初始管理员：username={} password={} （仅本次打印，请登录后立即修改）", username, password);
            log.warn("======================================================================");
            return;
        }
        for (Map<String, Object> admin : admins) {
            String userId = Rows.str(admin, "id");
            long has = db.count("SELECT COUNT(*) FROM sys_user_identity WHERE user_id=? AND provider='password' AND deleted_seq=0", userId);
            if (has == 0) {
                String password = Core.randomPassword();
                long now = Core.now();
                db.update("INSERT INTO sys_user_identity(id, user_id, provider, identifier, credential, allow_login, verified, verified_at, created_at) "
                                + "VALUES (?,?,'password',?,?,1,1,?,?)",
                        Core.ulid(), userId, userId, Security.hashPassword(password), now, now);
                log.warn("管理员 {} 缺少密码凭证，已生成临时密码：{}（仅本次打印）", Rows.str(admin, "username"), password);
            }
        }
    }
}
