# 家庭记账 · 跨端与后端

一个仓库装两件事：**Kuikly 跨端客户端**（`app/` + `client/` + `common/`）和 **Spring Boot 后端**（`server/`）。
目录分层对齐 `app / client / common / server` 四层单向依赖，版本集中在 `gradle/libs.versions.toml`。

> 原生微信小程序是**另一个独立仓库**：`../miniprogram`。本仓库不含小程序前端代码。

## 目录结构

```
family-finance/
├── app/                         各平台宿主壳工程
│   ├── androidApp/              Gradle 模块，Android 宿主
│   ├── h5App/                   Gradle 模块，H5 宿主
│   ├── miniApp/                 Gradle 模块，Kuikly 小程序宿主（dist 为壳工程）
│   ├── iosApp/                  Xcode 工程（需 macOS）
│   ├── ohosApp/                 DevEco 工程（需 DevEco Studio）
│   └── macApp/                  Xcode 工程（需 macOS）
├── client/                      Kuikly 客户端
│   ├── composer/                依赖组装（选哪个 impl-data 实现）
│   ├── contract/data|all/       客户端数据契约与聚合出口
│   ├── impl-data/network|mock/  契约实现：Ktor 网络 / 内存 mock
│   └── ui/                      app（根页面 + 全部 @Page）/ components / navigation / theme / feature:ledger
├── common/                      跨端共享，客户端与服务端共用
│   ├── domain/                  领域模型（纯 Kotlin，不依赖任何模块）
│   ├── api/                     对外 HTTP 契约与 DTO
│   ├── business/                业务规则
│   ├── foundation/              常量与基础工具（AppConfig）
│   └── shared/                  通用能力
├── server/                      Spring Boot 后端（Java 21，四层）
│   ├── bootstrap/               启动类、application.yml、集成测试
│   ├── adaptor/                 Controller（HTTP 入站适配）
│   ├── application/             用例与端口定义
│   └── infrastructure/          持久化与外部服务实现
├── home/                        首页静态站（发布到 GitHub Pages）
├── docs/                        设计文档、API 契约
├── .github/workflows/           CI：首页发布
├── ai_agents/                   非项目文件（已 gitignore）
├── gradle/libs.versions.toml    版本唯一来源
└── settings.gradle.kts
```

依赖方向：`app:* → client:* → common:* ← server:*`。细节见 `AGENTS.md` 与 `docs/dev/architecture.md`。

## 环境要求

- **JDK 21**（后端 Java 21；Kuikly / AGP 8.7 在 JDK 21 下已验证可构建）
- Android SDK：compileSdk 34、build-tools 34
- Node.js 18+（H5 / 小程序打包）
- iOS / 鸿蒙 / macOS 需各自原生工具链

## 常用命令

```bash
# 后端启动（http://localhost:8080/api/health）
./gradlew :server:bootstrap:bootRun

# 后端测试
./gradlew :server:bootstrap:test

# 鸿蒙 Kotlin 产物同步到宿主工程
./gradlew -c settings.ohos.gradle.kts :client:ui:app:copyOhosArtifacts
```

## 协议

AGPL-3.0，见 [LICENSE](LICENSE)。
