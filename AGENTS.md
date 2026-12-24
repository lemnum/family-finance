# AGENTS.md — 家庭记账（跨端 + 后端）

本仓库 = Kuikly 跨端客户端 + Spring Boot 后端。本文件是硬约束，改代码前必须先读。

## 0. 硬约束

- 开始工作前先读工作区 `../ai_agents/AGENTS.md`（工作区说明事实源）、`../ai_agents/README-本机环境与过程手册.md`（本机环境事实与构建口径，不进库）与 `../ai_agents/README.md`（产品需求固化区索引），并遵守工作区根 `../AGENTS.md` §2 的工作节奏与交付约束。
- 提交身份 `lemnum <lemnum@outlook.com>`，SSH 签名，SHA-256 仓库，remote 别名 `github-lemnum`。
- 不得用 `--no-gpg-sign` / `--no-verify` 绕过签名与钩子。
- 真实凭据（AppID / AppSecret / 云厂商 token / 口令 / 手机号）永不入库。
- 本仓库会推送到远端，按公开对待：不写域名、IP、真实身份、账号、凭据等可关联现实的信息。

## 1. 技术栈（版本不要随意升级）

| 项 | 版本 | 说明 |
|---|---|---|
| Kuikly | `2.11.0-2.1.21` | 版本号格式 `<Kuikly 版本>-<Kotlin 版本>`，必须成对 |
| Kotlin | `2.1.21` | Kuikly 只发布到 2.1.21 档位 |
| AGP | `8.7.3` | 支持 compileSdk 34 |
| Gradle | `8.14.3` | Spring Boot 4.2 要求 >= 8.14，同时兼容 AGP 8.7.3 |
| JDK | `21` | 前后端统一用 21 |
| Spring Boot | `4.2.0` | 后端框架，Java 21（后端刻意用 Java 不用 Kotlin） |
| SQLite（运行时） | `org.xerial:sqlite-jdbc` | 文件库 + WAL |
| Flyway | `flyway-core` + `spring-boot-flyway` | Boot 4 必须显式引 `spring-boot-flyway` |

所有版本只在 `gradle/libs.versions.toml` 维护，模块里禁止写死版本号。

## 2. 目录约定

- `app/` —— 各平台宿主壳（androidApp / h5App / miniApp 为 Gradle 模块；iosApp / ohosApp / macApp 为原生工程）
- `client/` —— Kuikly 客户端：composer / contract / impl-data / ui（`ui:feature:ledger` 为记账业务）
- `common/` —— 跨端共享：domain / api / business / foundation / shared
- `server/` —— Spring Boot 后端四层：application / adaptor / infrastructure / bootstrap
- `home/` —— 首页静态站
- `docs/` —— 随仓库分发的设计文档（架构见 `docs/dev/architecture.md`）
- 过程文件一律放工作区 `../ai_agents/`，不进本仓库

依赖方向：`app:* → client:* → common:* ← server:*`。UI 层只依赖 `client:contract:*`，
不直接依赖 `impl-data:*`；`@Page` 与 `kuikly` 插件只允许出现在 `client:ui:app`。

## 3. 边界

本仓库只放跨端客户端与后端代码，不放入原生小程序前端代码（那属于 `../miniprogram/`）。
