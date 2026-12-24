# docs

本仓库（Kuikly 跨端 + Spring Boot 后端）的设计文档：

- [dev/architecture.md](dev/architecture.md) — 目录职责、模块清单、依赖方向、构建约束
- [dev/sms.md](dev/sms.md) — 短信通道配置：本地 `log` / 线上阿里云短信认证（环境变量与 daily 对齐）
- [db/schema.md](db/schema.md) — 表设计（SQLite）：字段、约束、索引、hash 快照与投影口径
- [db/seed.sql](db/seed.sql) — 种子数据 INSERT 清单：系统维度 RBAC、账本维度角色模板/权限矩阵、系统配置、自检
- [domain/domain-model.md](domain/domain-model.md) — 领域模型：上下文、聚合/实体、值对象、领域服务、不变量、端口与事务边界
- [api/README.md](api/README.md) — 接口契约总则（响应包装、鉴权、错误码全集、限长、公共视图）与分域契约：`auth.md`、`admin.md`、`ledger.md`、`master.md`、`records.md`、`plan-budget.md`、`stats.md`（共 95 个接口，已在 `server/` 实现）

**本仓库会推送到远端，不写任何线上实况**：主机地址、机器规格、实测基准、服务器目录、
账号凭据一律只在工作区 `../ai_agents`（本地过程仓库）。需要部署实值的人去那里取。

契约与代码不一致时**以代码为准**，先改文档。

**当前阶段（V1）**：前端先只实现独立小程序 `../miniprogram/`；Kuikly `client/*` 与 `common:api` 本期不实现，后续按同一 HTTP/JSON 契约迁移。

临时草稿、调研资料请放 `../ai_agents/docs/`，不要混在这里。
