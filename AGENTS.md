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

## 2. 目录、模块职责与代码落位（硬约束）

### 2.0 顶层目录

- `app/` —— 各平台宿主壳（androidApp / h5App / miniApp 为 Gradle 模块；iosApp / ohosApp / macApp 为原生工程）
- `client/` —— Kuikly 客户端：composer / contract / impl-data / ui（`ui:feature:ledger` 为记账业务）
- `common/` —— 跨端共享：domain / api / business / foundation / shared
- `server/` —— Spring Boot 后端四层：application / adaptor / infrastructure / bootstrap
- `home/` —— 首页静态站
- `docs/` —— 随仓库分发的设计文档（架构见 `docs/dev/architecture.md`）
- `scripts/` —— 仓库工具脚本（git hooks）；`.github/` —— CI/CD 工作流
- 过程文件一律放工作区 `../ai_agents/`，不进本仓库

### 2.1 落位总则

1. **按职责选模块，不按方便选模块**：新代码必须落在下表职责匹配的模块；任何模块都不承担“顺手放一下”的杂项代码。
2. **同一规则只实现一份**：客户端与服务端都要用的领域规则（日期、金额、ULID、周期、权限目录、规范 JSON 等）只能写 `common:domain`，由 `server:application` 通过 `Core` 等适配消费；禁止在后端 `Core`/`usecase` 或客户端再写一份等价实现。
3. **不准跨层直调**：严格按 §2.6 的依赖方向落位，禁止逆流依赖与跨层越权（如 Controller 写 SQL、Usecase 引 Web、UI 直接引 `impl-data`）。
4. **不确定归属时**：先查本表与 `docs/dev/architecture.md`；仍不确定按工作区 `../AGENTS.md` §2.1 先出方案，**不得擅自新建模块、新顶层目录或跨层放代码**。
5. **新增模块或顶层目录**必须同步三处：`settings.gradle.kts`、`docs/dev/architecture.md`、本文件。

### 2.2 app（平台宿主壳）

| 模块 | 职责 | 只允许放 | 禁止放 |
|---|---|---|---|
| `app:androidApp` | Android 宿主：Kuikly 页面容器与平台适配 | `KuiklyRenderActivity`、`MainActivity`、`adapter/` 各类 Kuikly 平台适配器（图片/路由/线程/日志/异常）、Android 资源与清单 | 业务页面、业务逻辑、网络请求、`@Page` |
| `app:h5App` | H5 宿主入口 | `Main.kt` 启动挂载、`resources/index.html`、Webpack 配置 | 同上 |
| `app:miniApp` | Kuikly 微信小程序宿主 | `Main.kt`（App 生命周期入口）、`dist/` 壳工程与产物同步 | 同上；原生小程序页面属于 `../miniprogram/` |
| `app:iosApp` / `app:macApp` | iOS / macOS 原生宿主（当前仅 README 占位） | 原生工程壳与启动文件 | 同上 |
| `app:ohosApp` | 鸿蒙原生宿主工程 | `EntryAbility`、`KuiklyViewDelegate` 等 ArkTS 宿主与渲染委托 | 同上 |

规则：平台专有 API（相机、相册、定位、文件等）只能在 `app:*` 内做适配，跨端代码不得出现平台判断；宿主壳只依赖 `client:ui:app`，不得直接依赖 `client:impl-data:*`。

### 2.3 client（Kuikly 客户端）

| 模块 | 职责 | 只允许放 | 禁止放 |
|---|---|---|---|
| `client:ui:app` | UI 应用装配层：根页面 + **全部 `@Page` 页面入口** | `@Page` 页面类、页面路由注册、全局装配 | 业务实现细节（下沉到 `ui:feature:*` / `components`） |
| `client:ui:feature:ledger` | 记账业务 UI（账目/账单等页面内容组件） | 记账域页面视图组件、页面内交互状态 | 网络请求、平台 API、`@Page`（页面入口只能在 `ui:app`） |
| `client:ui:components` | 跨 feature 复用的通用 UI 组件 | 纯展示/交互组件 | 依赖 `ui:feature:*`、`impl-data:*` 或具体业务规则 |
| `client:ui:navigation` | 页面导航与路由封装 | 导航栈、转场/路由工具 | 具体业务页面 |
| `client:ui:theme` | 主题、颜色、字体、尺寸、资源 | 设计令牌与资源封装 | 业务组件 |
| `client:composer` | 客户端组装/依赖注入：把 `contract` 接口绑定到 `impl-data` 实现 | 依赖装配代码 | 业务 UI、契约定义 |
| `client:contract:data` | 客户端数据契约（接口、模型） | 接口与纯数据模型（只依赖 `common:domain`） | 网络库、平台 API、任何实现类 |
| `client:contract:all` | 契约聚合出口 | 仅 `api` 转发 | 实现代码 |
| `client:impl-data:network` | 契约的网络实现 | HTTP/Ktor 请求、序列化、网络实现（依赖 `common:api`） | UI、页面 |
| `client:impl-data:mock` | 契约的内存 mock 实现 | 预览/测试用 mock 数据与实现 | 生产环境网络调用 |

规则：`@Page` 与 `kuikly` Gradle 插件只允许出现在 `client:ui:app`；页面名全局唯一。业务 UI 模块（`ui:components` / `ui:navigation` / `ui:theme` / `ui:feature:*`）只依赖 `client:contract:*`，**不得直接依赖 `client:impl-data:*`**；只有 `client:ui:app` 可依赖 `client:composer` 完成装配。

### 2.4 common（跨端共享）

| 模块 | 职责 | 只允许放 | 禁止放 |
|---|---|---|---|
| `common:domain` | 纯 Kotlin 领域内核：值对象（业务日期、金额、ULID、计划周期、权限目录、规范 JSON）与领域规则（SHA-256、记录链、流水/期初类型、计划周期推进、预算期间、主数据校验与限长、资产成本分摊、本息归一化） | 无框架、无 I/O 的领域值对象、领域规则与 `commonTest` | 任何模块依赖、网络、数据库、平台 API、UI、错误码映射、HTTP 契约 |
| `common:api` | 跨端 HTTP 契约事实源：请求/响应契约视图（`ApiModels*.kt`）、响应壳（`ApiEnvelope`/`PageResult`）、错误码目录 `ErrorCodes`（含 `httpStatus` 映射） | `data class` 契约视图、错误码常量与纯映射函数、`commonTest` | 业务逻辑、网络实现、持久化、依赖 `server:*` |
| `common:business` | 跨端业务规则：`AuthRules`（手机号/用户名/邀请码/密码/昵称）、`LedgerRoleRules`（账本角色码、审计者只读）、`MoneyInput`（元↔分解析与格式化） | 不依赖平台与持久化的业务校验/口径规则、`commonTest` | 网络、数据库、UI、与 `common:domain` 重复的领域规则 |
| `common:foundation` | 全局常量与平台无关基础工具（`AppConfig`） | 标量常量、纯函数 | 依赖其他 common 模块、框架 |
| `common:shared` | 通用能力（当前空壳，依赖 `foundation`） | 跨端通用工具 | 特定业务功能 |

规则：`common:domain` **零依赖**，不引入任何框架/平台 API，改动必须保持多平台目标可编译且 `commonTest` 通过；所有 `common:*` 不得依赖 `app:*` / `client:*` / `server:*`；服务端以 `jvm()` 变体消费 `common:domain` / `common:api` / `common:business`（`server:application` 用 `api(...)` 传递 `common:domain`，`implementation(...)` 引 `common:api` 与 `common:business`；`server:adaptor` 直接引 `common:api` 复用 `ErrorCodes`）。

### 2.5 server（Spring Boot 后端，Java 21）

| 模块 | 职责 | 只允许放 | 禁止放 |
|---|---|---|---|
| `server:application` | 用例编排与事务边界 + 端口定义 | `usecase/` 业务用例、`domain/` 服务端适配（`Core`/`ApiException`/`Body`/`Rows`/`RecordDraft`/`JsonUtil`/`Security`）、`port/`（`SqlGateway`、`SmsSender`、`LookupRepository`、`CategoryTemplateRepository` 等仓储端口） | Web/Controller、数据库驱动、SQL 字符串、外部服务实现、平台入口 |
| `server:adaptor` | HTTP 入口与适配 | `controller/` 各 Controller、`config/AuthFilter`、`web/ApiResponse`（契约委托 `common:api` 的 `ErrorCodes`）与 `GlobalExceptionHandler` | 业务规则、SQL、持久化实现、直接依赖基础设施实现 |
| `server:infrastructure` | 技术实现与外部集成 | `persistence/JdbcSqlGateway`（`SqlGateway` 的 JDBC 实现）与 `persistence/Jdbc*Repository`（各仓储端口的 SQL 实现）、`integration/aliyun`、`integration/sms`、`bootstrap/AdminBootstrapRunner`、Flyway 迁移脚本 `resources/db/migration/V*.sql` | Controller、业务用例、被 application/adaptor 反向依赖 |
| `server:bootstrap` | 唯一可执行入口：启动、配置装配与集成测试 | `FamilyFinanceApplication`、`application.yml`、`test` 下的端到端 API/流程测试 | 业务规则、Controller、持久化实现 |

规则：

- 依赖方向仅允许 `adaptor → application ← infrastructure`，`bootstrap → {adaptor, application, infrastructure}`；`adaptor` 与 `infrastructure` 不得互相依赖。
- `application` 不引 Web、不引数据库驱动，外部能力一律经 `port` 访问；所需持久化/外部服务实现放 `infrastructure`。
- 通用领域规则消费 `common:domain`，通用业务校验/展示口径消费 `common:business`，HTTP 契约与错误码消费 `common:api`；`Core` 只保留服务端职责（时区适配、随机源、错误码适配、哈希），不得重新实现 common 已有规则。
- 现状说明：`LookupSupport`、`TemplateSupport` 的 SQL 已迁入 `infrastructure/persistence` 仓储实现；`AuthService` / `AdminService` / `LedgerService` / `MasterService` / `PlanService` / `RecordService` / `StatsService` 的业务 SQL 仍以字符串形式写在 `application/usecase` 内经 `SqlGateway` 执行（历史实现，收敛计划见 `../ai_agents/docs/02-common领域内核与后端接入方案.md`）。**新增 SQL 一律写成 `infrastructure/persistence/Jdbc*Repository` 实现 `application/port` 的仓储接口**，不得在 adaptor 或 Controller 写 SQL，也不要继续在 usecase 内新增 SQL 字符串。
- 建表脚本只放 `server/infrastructure/src/main/resources/db/migration`，只追加不修改；后端保持 Java（不引入 Kotlin 业务代码），共享内核在 `common:domain`。

### 2.6 依赖方向与模块边界

```
app:*  ──▶ client:*  ──▶ common:*  ◀── server:*
server:bootstrap ──▶ server:{adaptor, application, infrastructure}
```

- `common:domain` 零依赖、无框架；`common:*` 不得依赖 `client:*` / `server:*` / `app:*`。
- `client:*` 不得依赖 `server:*` / `app:*`；`server:*` 不得依赖 `client:*` / `app:*`。
- UI 层只依赖 `client:contract:*`，不直接依赖 `impl-data:*`；只有 `client:ui:app` 可依赖 `composer` 做装配，且不得直接引 `impl-data:*`。
- `@Page` 与 `kuikly` 插件只允许出现在 `client:ui:app`；除 `ui:app` 外 UI 模块不得应用 `kuikly` 插件。
- 所有版本号只在 `gradle/libs.versions.toml` 维护，模块内禁止写死版本号。

### 2.7 常见改动落位速查

| 改动类型 | 落位 |
|---|---|
| 新增/修改 HTTP 接口 | `docs/api/*.md` 契约 → `common:api` 契约视图/错误码 → `server:adaptor` Controller → `server:application` usecase（+ port）→ 需要持久化时 `server:infrastructure` 仓储实现 |
| 新增共享领域规则/值对象 | `common:domain` + `common/domain/src/commonTest`（并由后端 `Core`/usecase 消费） |
| 新增跨端业务校验/口径规则 | `common:business` + `common/business/src/commonTest`（小程序侧镜像到 `utils/`，服务端 usecase 消费） |
| 新增跨端请求/响应 DTO 或错误码 | `common:api`（契约视图、`ErrorCodes`）+ `docs/api/` |
| 新增表/字段或种子数据 | `server/infrastructure/.../db/migration/V{n}__*.sql`（只追加）+ `docs/db/schema.md` |
| 新增外部服务集成（短信等） | 端口在 `server:application/port`，实现在 `server:infrastructure/integration` |
| 新增客户端页面 | `client:ui:app` 新增 `@Page` 入口 + `client:ui:feature:*` 页面视图 + 经 `client:contract:*` 取数 |
| 新增跨 feature 复用组件 | `client:ui:components` |
| 主题/颜色/字体/资源 | `client:ui:theme` |
| 平台能力适配（相机/相册/文件等） | 各平台 `app:*` 宿主壳 |
| 测试 | 单元测试进 `common:*` 的 `commonTest` 与 `server:{application,adaptor,infrastructure}/src/test`；端到端 API 测试进 `server:bootstrap/src/test`（详见 §2.8） |
| AI 过程文件、脚本、抓包、日志、临时文件 | 工作区 `../ai_agents/` 对应子目录，不进本仓库 |

### 2.8 测试落位与验收口径

| 层 | 位置与框架 | 覆盖对象 |
|---|---|---|
| 共享内核 | `common/{domain,api,business}/src/commonTest`（kotlin.test） | 值对象、规则、错误码目录、契约视图的边界用例 |
| 后端单元测试 | `server/{application,adaptor,infrastructure}/src/test`（JUnit 5 + AssertJ，不起 Spring 容器） | `application/domain` 工具（`Core`/`Body`/`Rows`/`Security`/`JsonUtil`/`RecordDraft`）、adaptor 包装/异常映射/`AuthFilter`、infrastructure `Jdbc*` 持久化 |
| 后端接口测试 | `server/bootstrap/src/test`（`@SpringBootTest(RANDOM_PORT)` + `@ActiveProfiles("test")`） | 按 `docs/api/*.md` 分域验 HTTP 契约：成功路径 + 至少一个错误码/越权路径；公共支撑见 `ApiTestSupport`（造管理员/普通用户、验证码解析、响应壳断言） |
| 小程序 | `../miniprogram/test/*.test.js`（`node --test`，无第三方依赖） | `utils/` 的金额/月份/类别/展示行/请求封装/接口路径 |

- 新增或修改接口时，必须同步补 `server:bootstrap` 的 HTTP 用例（不能只测 service）。
- 接口用例共享同一 SQLite 测试库与 `system_config`：改动配置、角色模板或注册邀请的用例要自行恢复默认（如 `registration_open=false`、`registration_invite_channels=code,phone`、模板 `category.write=0`），避免污染其他用例。
- 验收以实际执行结果为准：按 `../ai_agents/README-本机环境与过程手册.md` 跑全量测试，以 `*/build/test-results/*/TEST-*.xml` 的 `tests/failures/errors` 计数，不把 UP-TO-DATE 或编译通过当验收。

## 3. 边界

本仓库只放跨端客户端与后端代码，不放入原生小程序前端代码（那属于 `../miniprogram/`）。
首页静态站 `home/` 只放纯静态 HTML（`src/index.html`），不放业务代码。
