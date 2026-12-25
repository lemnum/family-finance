# 架构与目录职责

> 面向修改本仓库的人。新增文件前先在这里确认「属于哪个目录、承担什么职责」。

## 1. 项目概览

家庭记账：给一家人用的记账小程序。Kotlin Multiplatform 单仓多模块，
Kuikly 客户端 + Spring Boot 服务端，共享 `common` 层。

| 项 | 值 |
|---|---|
| 语言 / 工具链 | 客户端 Kotlin 2.1.21，服务端 Java 21，JDK Toolchain 21 |
| 客户端 | Kuikly 2.11.0（六端：Android / iOS / HarmonyOS / H5 / 小程序 / macOS） |
| 服务端 | Spring Boot 4.2.0（Java） |
| 目标平台 | `android` / `js(browser)` / `ios*` / `macos*`，鸿蒙走 `ohosArm64` 独立构建链 |
| 构建 | Gradle Wrapper 8.14.3，AGP 8.7.3 |

> **当前阶段（V1）**：前端首期只实现独立小程序（`../miniprogram/`），已含登录、建账、首页汇总/待办、记账、明细骨架。本仓库的 Kuikly `client/*`、`app/*` 本期未实现，后续按 `common:api` / `docs/api/` 的 HTTP/JSON 契约迁移。服务端已按 `docs/domain/domain-model.md` 与 `docs/api/` 实现全部接口：`server:application`（domain 服务端语义 + usecase + port）、`server:adaptor`（Controller + AuthFilter + 统一异常）、`server:infrastructure`（`SqlGateway` JDBC 实现 + 仓储实现 + 管理员自举 Runner）。

**共享内核（2026-12-25 起）**：`common:domain` 落地纯 Kotlin 领域规则（值对象 `BusinessDate` / `Money` / `Ulid` / `PlanPeriod` / `LedgerPermissions` / `CanonicalJson`，以及 `Sha256` / `RecordChain` / `RecordTypes` / `PlanCycle` / `BudgetPeriod` / `MasterRules(Limits)` / `AssetRules` / `LoanRules`），`server:application` 通过 `api(project(":common:domain"))` 实际消费；`common:api` 落地契约视图与 `ErrorCodes` 错误码目录（`ApiException.httpStatus()`、`ApiResponse.ok()` 已改为消费 `ErrorCodes`）；`common:business` 落地 `AuthRules` / `LedgerRoleRules` / `MoneyInput`（`AuthService` / `AdminService` / `LedgerService` 已消费）。持久化：`LookupSupport`、`TemplateSupport` 的 SQL 已迁入 `infrastructure.persistence`（`JdbcLookupRepository`、`JdbcCategoryTemplateRepository`）；其余用例 SQL 仍经 `SqlGateway` 在 usecase 内执行，收敛路径见工作区 `../ai_agents/docs/02-common领域内核与后端接入方案.md`。

## 2. 顶层目录

| 目录 | 职责 | 边界约束 |
| --- | --- | --- |
| `app/` | 各平台**入口壳**：启动、打包、平台适配 | 只放平台启动相关代码，业务逻辑不得写在这里 |
| `client/` | Kuikly 客户端：契约、数据实现、UI | 只依赖 `common/*`，不得被 `common/*` 反向依赖 |
| `common/` | 跨端共享层：领域、契约、业务规则、基础设施 | 客户端与服务端共用，禁止引入 `client/*`、`server/*` |
| `server/` | Spring Boot 服务端（分层架构，Java） | 只有 `server:bootstrap` 是可执行入口 |
| `home/` | 首页静态站（发布到 GitHub Pages） | 纯静态 HTML，无构建期依赖 |
| `docs/` | 设计与开发文档 | |
| `.github/` | CI/CD 工作流 | 改动工作流需说明影响 |
| `ai_agents/` | **非项目文件唯一允许存放地** | 已 gitignore，不参与构建与提交 |

## 3. 模块清单（`settings.gradle.kts` 实际 include 的）

```
:app:androidApp             Android 入口（assembleDebug 产出 APK）
:app:h5App                  H5 入口
:app:miniApp                Kuikly 小程序入口（产物同步到 dist/）

:client:composer            客户端组装 / 依赖注入
:client:contract:data       客户端数据契约（接口、模型）
:client:contract:all        契约聚合出口
:client:impl-data:network   契约实现：Ktor 网络
:client:impl-data:mock      契约实现：内存 mock
:client:ui:app              UI 应用装配 + 根页面 + **全部 @Page**
:client:ui:components       公共 UI 组件
:client:ui:navigation       页面导航
:client:ui:theme            主题、字体、资源
:client:ui:feature:ledger   业务功能：账目 / 账单

:common:domain              领域模型（纯 Kotlin，无框架依赖）
:common:api                 对外 HTTP 契约 / DTO
:common:business            业务规则（依赖 domain、shared）
:common:foundation          常量与基础工具
:common:shared              通用能力

:server:application         应用层 / 用例（Java）
:server:infrastructure      技术实现（持久化等）
:server:adaptor             适配层（HTTP 入口）
:server:bootstrap           启动与装配，唯一可执行入口

:home                       首页站点
```

## 4. 依赖方向（单向，禁止逆流）

```
app:*            ─┐
                  ├─→ client:*（contract / ui / composer）
client:*         ─┘        │
                           ↓
server:bootstrap ─→ server:{adaptor, application, infrastructure}
                           ↓
                    common:{business, api, foundation, shared}
                           ↓
                    common:domain
```

硬性规则：

- `common:domain` 不依赖任何其他模块，也不引入框架依赖
- `common:*` 不得依赖 `client:*` / `server:*` / `app:*`
- UI 层只依赖 `client:contract:*`，**不得直接依赖 `impl-data:*`**；实现由 `client:composer` 装配
- `@Page` 与 `kuikly` Gradle 插件只允许出现在 `client:ui:app`

## 5. 两个容易踩的构建约束

**Kuikly 插件只能在一个模块应用。** 插件会为每个应用它的模块生成 `KuiklyCoreEntry`，
多个模块各自生成一份，Android 合并 dex 时会报 `Type ... is defined multiple times`。
`client:ui:*` 里除 `ui:app` 外，都只引 `libs.kuikly.core` / `libs.kuikly.compose` 依赖，不应用插件。

**`@Page` 集中在一处。** 页面靠 KSP 扫描生成入口，处理器要按每个编译目标挂载。
集中在 `ui:app` 只需配 7 个 `ksp*` 依赖；散开会让每个 feature 模块重复配置，
且页面名（全局唯一）跨模块冲突时更难排查。

## 5.1 后端持久化与原生镜像

后端持久化是 **Spring JDBC（`JdbcTemplate`）+ SQLite**（不是 JPA；虽然依赖里带 MyBatis-Plus 自动配置，但业务代码未使用它，全部经 `SqlGateway` / `JdbcTemplate`），并且要能编成 GraalVM 原生可执行文件：

- **分层不变**：SQL 只允许出现在 `infrastructure`（`persistence/JdbcSqlGateway` 与 `persistence/Jdbc*Repository`）；`application` 只声明端口（`port/SqlGateway`、`port/LookupRepository`、`port/CategoryTemplateRepository` 等）并做编排；`adaptor` 不直接访问持久化。
- **过渡现状**：`AuthService` / `LedgerService` / `MasterService` / `PlanService` / `RecordService` / `StatsService` / `AdminService` 等用例的 SQL 尚未全部迁出，仍以字符串经 `SqlGateway` 执行；**新增 SQL 一律写到 `infrastructure` 的仓储实现并通过 `application.port` 暴露**，不要继续写进 usecase。
- **AOT 需要显式提示**：JDBC 行以 `Map`（小写列名）读取，无 ORM 实体反射登记；`nativeCompile` 带 `--no-fallback`。
- **AOT 产物要手动挂进镜像**：Boot 4.2 + native-build-tools 1.1.20 组合里，`bootstrap`
  显式把 `aot` source set 的 runtimeClasspath 挂到 native 二进制上。

**数据口径按 SQLite 定**：时间存 UTC 毫秒 `INTEGER`、布尔 `INTEGER 0/1`、枚举 `TEXT`；
逻辑删除 `deleted_seq=0` 有效；WAL + `busy_timeout=5000` + 短事务，本期单实例。
PRAGMA 写进 JDBC URL、Hikari 池大小 1、库文件目录由 `main()` 在 `run` 前预建。

**建表脚本只放 `server/infrastructure/src/main/resources/db/migration`**，只追加不修改。
Boot 4 必须显式引 `spring-boot-flyway` 模块，只引 `flyway-core` 不会触发迁移。

## 5.2 测试分层

- **单元测试**：`common:*` 的 `commonTest`（值对象/规则/错误码/契约）与 `server/application`、`server/adaptor`、`server/infrastructure` 的 `src/test`（纯 JUnit 5 + AssertJ，不启动 Spring；持久化测试用 `jdbc:sqlite::memory:` 建临时表验证 `Jdbc*Repository` 的 SQL 口径）。
- **接口测试**：`server/bootstrap/src/test`，`@SpringBootTest(RANDOM_PORT)` + `@ActiveProfiles("test")`，经真实 HTTP 调 `docs/api/*.md` 的接口（`ApiFlowTests` 走全流程，其余按域分文件：`AuthProfileApiTests`、`MasterCrudApiTests`、`StatsPlanApiTests`、`AdminApiTests` 等），公共造数与断言在 `ApiTestSupport`。
- **小程序测试**：`../miniprogram/test/*.test.js`，用 Node 内置 `node:test` 测 `utils/` 纯函数与请求封装（`wx` / `getApp` 用全局 stub），`node --test` 运行，不进小程序包。
- 边界：接口测试共享同一测试库，涉及 `system_config`、角色模板、注册邀请的用例必须恢复默认值；新增接口必须同时补接口测试（成功 + 错误码）。

## 6. 新增模块的三步

1. `settings.gradle.kts` 中 `include(":a:b")`；
2. 需要新依赖/插件版本时，补**根** `gradle/libs.versions.toml`；
3. 在本文 §3 登记职责与依赖关系；若影响分层规则，同步 `AGENTS.md` §2 / §3。

模块若参与客户端 UI 或鸿蒙构建，还要额外写 `build.ohos.gradle.kts` 并在
`settings.ohos.gradle.kts` 的 `ohosModules` 里登记。
