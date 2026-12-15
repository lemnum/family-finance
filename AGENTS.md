# AGENTS.md — family-finance 后端仓库

## 0. 硬约束

- 开始工作前先读工作区 `../ai_agents/README.md`（本机环境事实与构建口径，不进库）。
- 提交身份 `lemnum <lemnum@outlook.com>`，SSH 签名，SHA-256 仓库，remote 别名 `github-lemnum`。
- 不得用 `--no-gpg-sign` / `--no-verify` 绕过签名与钩子。
- 真实凭据（AppID / AppSecret / 云厂商 token / 口令 / 手机号）永不入库。

## 1. 职责

本仓库只放服务端代码：HTTP API、领域逻辑、数据访问、数据库迁移、部署配置。
不放入小程序前端代码（那属于 `../miniprogram/`）。

## 2. 目录

- `server/` —— 后端模块
- `docs/` —— 随仓库分发的设计文档
- 其余顶层目录需先在此登记再创建

## 3. 技术栈

Java 21 / Spring Boot 4.2.0 / SQLite。运行时 SQLite 单写者，注意并发写入与启动期清理。
