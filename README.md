# family-finance

家庭记账小程序的服务端。对 `miniprogram/` 提供 HTTP API，负责账目、分类、预算、成员与统计报表。

## 技术栈

- Java 21
- Spring Boot 4.2.0
- SQLite（运行时单文件数据库）

## 目录约定

- `server/` —— 后端模块（源码、构建、 migrations）
- `docs/` —— 随仓库分发的设计文档（表结构、接口契约等）
- 过程文件一律放工作区 `../ai_agents/`，不进本仓库

## 开发

```bash
# 编译与测试（构建口径见工作区 ai_agents/README.md）
# 启动后由小程序通过 HTTP API 访问
```

## 协议

AGPL-3.0，见 [LICENSE](LICENSE)。
