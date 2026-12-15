/**
 * 基础设施层：持久化、外部服务、缓存等技术实现。
 *
 * <p>依赖规则：实现 {@code io.github.lemnum.financelication} 中声明的端口，
 * 不允许被 application / adaptor 反向依赖。
 *
 * <p>持久化用 MyBatis-Plus（不是 JPA）。运行时数据库是 SQLite（文件库 + WAL +
 * {@code busy_timeout=5000}，本期单实例），PostgreSQL 仅用于测试/对照验证。
 * 迁移脚本放 {@code src/main/resources/db/migration}，只追加不修改。
 */
package io.github.lemnum.finance.infrastructure;
