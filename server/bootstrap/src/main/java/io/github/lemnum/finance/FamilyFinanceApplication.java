package io.github.lemnum.finance;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 家庭记账后端启动类。
 *
 * <p>装配顺序：bootstrap 引入 adaptor / infrastructure / application，
 * 由 {@code io.github.lemnum.finance} 包扫描把三层 Bean 全部纳入容器。
 */
@SpringBootApplication
public class FamilyFinanceApplication {

    private static final Logger log = LoggerFactory.getLogger(FamilyFinanceApplication.class);
    private static final String DEFAULT_DB_PATH = "./data/family-finance.db";

    public static void main(String[] args) {
        ensureSqliteDirectory(args);
        SpringApplication.run(FamilyFinanceApplication.class, args);
    }

    /**
     * SQLite 不会替你建目录：路径的父目录不存在时报 {@code SQLITE_CANTOPEN}。
     * 必须在 Spring 启动前做——Flyway 在容器初始化阶段就要连库。
     * 路径优先级：命令行 {@code --db.path=} > 环境变量 {@code DB_PATH} > 默认路径。
     */
    private static void ensureSqliteDirectory(String[] args) {
        String path = System.getenv().getOrDefault("DB_PATH", DEFAULT_DB_PATH);
        for (String arg : args) {
            if (arg.startsWith("--db.path=")) {
                path = arg.substring("--db.path=".length());
            }
        }
        if (path.startsWith("file:") || path.contains("mode=memory")) {
            return;
        }
        Path parent = Paths.get(path).toAbsolutePath().getParent();
        if (parent == null) {
            return;
        }
        try {
            Files.createDirectories(parent);
        } catch (Exception ex) {
            log.error("无法创建 SQLite 目录 {}", parent, ex);
        }
    }
}
