# 接口契约（V1 · 已实现）

本目录是服务端 HTTP/JSON 契约：字段、错误码、权限、事务后置条件与 `docs/db/schema.md`、`docs/domain/domain-model.md` 一一对应。
**实现状态**：本目录 103 个接口已全部在 `server:adaptor`（控制器 + L1 鉴权）、`server:application`（领域规则与用例）、`server:infrastructure`（SQLite/JDBC 端口实现）落地，另有 `GET /api/health`（不参与统一包装）保留；接口冒烟测试通过（登录 → 建账 → 类别/账户/记录/退款/负债/资产提取/计划滚动/预算/统计/邀请/链校验/账单导入）。后续改动先改本契约再改代码。

**客户端范围（本期定）**：前端先只实现独立小程序 `../miniprogram/`（原生 WXML/JS，`utils/request.js` 发 `wx.request`）；
Kuikly `client/*`、`common:api` 本期**不实现**，将来按本契约迁移。因此契约只依赖 HTTP + JSON，不绑定任何客户端框架，也不暴露数据库结构。

| 文件 | 覆盖 | 接口数 |
|---|---|---:|
| [auth.md](auth.md) | 图形验证、发短信、静默登录、验证码登录、密码登录、邀请码兑换、当前用户、改资料 / 改密码 / 偏好 | 10 |
| [admin.md](admin.md) | 管理端：概览、用户、启停、角色分配、能力覆盖、系统配置、注册邀请、系统审计日志、账本角色模板 | 14 |
| [ledger.md](ledger.md) | 账本列表 / 创建 / 详情 / 改设置 / 归档、成员（含备注 / 退出 / 转让创建者）、角色矩阵、账本邀请与被邀请 | 18 |
| [master.md](master.md) | 类别模板、类别、标签、账户（含期初 / 删除）、资产（买入 / 提取）、负债（登记 / 修改） | 25 |
| [records.md](records.md) | 记一笔（含退款）、明细列表（有效态 / 审计全量）、逻辑单详情（冲红链）、修改、删除 | 5 |
| [plan-budget.md](plan-budget.md) | 长期计划（含暂停 / 恢复 / 结束）、按期预设、唯一待办（确认 / 跳过 / 编辑）、预算 | 17 |
| [stats.md](stats.md) | 首页汇总、统计汇总 / 分类 / 趋势 / 人员 / 财产 / 预算对比、配置事件、链校验 | 9 |
| [import.md](import.md) | 微信 / 支付宝账单文件预览解析、确认入账（整批事务、去重、跨账本）、映射记忆规则增删查 | 5 |
| **合计** | 另加 `GET /api/health`（现状保留，不参与包装） | **103** |

---

## 1. 响应包装与分页

除 `GET /api/health` 外，所有接口返回同一层壳（与 `adaptor/web/ApiResponse` 一致）：

```json
{ "code": 0, "message": "ok", "data": {} }
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `code` | int | `0` 成功；非 0 见 §4。**前端按千位段决定交互**，不按具体码硬编码 |
| `message` | string | 可直接展示给用户的中文；成功恒为 `"ok"` |
| `data` | object / array / null | 失败恒为 `null` |

- HTTP 状态码只表达大类：`200` / `400` / `401` / `403` / `404` / `409` / `429` / `500` / `502` / `503`，与 `code` 千位段对应。
- 失败响应示例：`HTTP 403 { "code": 3006, "message": "当前账号没有该操作的权限", "data": null }`
- **403 不弹 toast 的原则只适用于"按钮本不该渲染"的场景**；账本权限不足（`3006`/`3007`）前端应按"按钮隐藏/置灰"处理，走到说明前端漏判。其余 4xx 可展示 `message`。

**分页**（所有 `GET` 列表若标注「分页」都返回同一个对象）：

```json
{ "items": [], "total": 123, "page": 1, "size": 20, "hasMore": true }
```

- `page` 从 1 开始；`size` 默认 20、最大 100（越界 `1018`）；`hasMore = page * size < total`。
- 不分页的固定小列表（如成员、角色、类别树、计划预设、预算行）`data` 直接是数组。
- 排序规则写在各接口内；未写默认按 `createdAt DESC, id DESC`。

---

## 2. 鉴权与权限

### 2.1 登录态

```
Authorization: Bearer <token>
```

- 无状态 HMAC-SHA256 签名 token：载荷 `userId`、`tokenVersion`、`expireAt`，TTL 7 天；密钥来自环境变量（不入库、不回显）。
- 无 token 表、**无服务端登出接口**：退出 = 前端丢弃 token。
- 拦截器（L1，覆盖 `/api/**` 除公开路径）逐请求校验：签名 / 过期 / 用户存在且 `status='active'` / `token_version` 与当前行一致；任一不满足 → `401`（`2001` 无或坏 token，`2002` 过期，`2003` 版本失效或账号已停用）。
- **免 token 路径**：`GET /api/health`、`GET /api/auth/captcha`、`POST /api/auth/sms/send`、`POST /api/auth/login/**`、`POST /api/auth/invite/redeem`。
- 登录成功返回 `{ "token": "...", "me": MeView }`；个人资料 / 改密码 / 偏好走 `/api/me/*`。
- **无 refresh 端点**：到期重新走登录；`token_version` 在禁用、解禁、换绑时递增（改密码不递增）。

### 2.2 两层鉴权（L2 在用例内）

| 入口 | 要求 | 失败码 |
|---|---|---|
| 平台接口 `/api/admin/**` | `AccessPolicy.requireSystem(userId, permCode)`：`is_super` 短路 → 角色权限命中 `scope='system'` | 无权限 `403/3001` |
| 账本接口 `/api/ledgers/{ledgerId}/**` | 先 `ledger` 存在且当前用户是 `active` 成员（`deleted_seq=0`）；写操作还要求 `ledger.status='active'` | 不存在/非成员 **`404/4001`（不暴露存在性）**；归档拒写 `403/3008` |
| 账本权限点 | `owner_member_id == member.id` 短路；否则 `ledger_role_permission.allow=1` | 缺权限 `403/3006`；仅 owner 操作 `403/3007`；`auditor` 只读同 `3006` |
| 资源反查 | 路径里的 `accountId`/`categoryId`/`assetId`/`liabilityId`/`logicalRecordId`/`pendingId`/`memberId` 必须属于该账本且有效 | 对应 `4xxx` |
| 读视图 / 审计 / 链校验 | 所有 active 成员（无权限点） | `404/4001` |

**两维度互不继承**：`ROLE_ADMIN` 不因 `is_super` 获得任何账本权限，也不是任何账本默认成员；需由该账本 owner 用 `ledger_invite` 以 `maintainer`/`auditor` 邀请加入。

各接口头部「鉴权 / 权限」记号：
- `公开` = 免 token；`登录` = 需有效 token；
- `系统: <perm>` = `requireSystem`；`账本: <perm>` = `requireLedger`；`账本: 成员` = 是 active 成员即可；`仅 owner` = owner 专属（`member.invite` 等）。

---

## 3. 字段与格式约定

| 项 | 约定 |
|---|---|
| ID | 字符串 ULID（26 位）；客户端不解析形态 |
| 时间戳 | UTC 毫秒整数（`createdAt` / `expireAt` / `joinedAt` 等） |
| 业务日期 | `"YYYY-MM-DD"`（`businessDate` / `startDate` / `endDate` / `periodKey`）；合法范围 `[账本创建日, 今天]`，按 `Asia/Shanghai` 取今天 |
| 金额 | 整数分（`amount` / `balance` / `costAmount` 等）；前端 ÷100 展示；写请求须为正整数（冲红由服务端生成） |
| 上传 | 账单导入预览为 `multipart/form-data`（`file` + 表单字段），单文件 ≤ 10MB；其余接口一律 JSON |
| 布尔 | JSON `true` / `false`（DB 存 0/1） |
| 枚举 | 小写下划线或点分字符串，见各接口；未知枚举 `1005` |
| JSON 字段名 | camelCase；DB 列 snake_case |
| null | 请求里 `null` 与省略同义（= 不修改 / 继承），要显式清空请用各接口定义的显式字段（如 `clearedFields`）或全量 `PUT` 语义 |
| 数组标签 | `tagIds: string[]`；单笔 ≤10 个（`1004`） |

**输入限长（超限 `1004`，不截断）**

| 字段 | 上限 | 字段 | 上限 |
|---|---|---|---|
| 人名快照（actor/owner） | 32 字符 | 类别名 | 32 字符（层级 ≤3） |
| 账户名 | 32 字符（尾号 4 位） | 标签名 | 24 字符（单笔 ≤10 个） |
| 资产名 | 40 字符 | 备注 `remark` | 200 字符 |
| 账本名 / 负债名 / 计划名 | 32 字符 | 昵称 | 20 字符 |
| 用户名 | 4–20 位 `[a-z][a-z0-9_]{3,19}` | 密码 | 8–64 位，含字母与数字 |

用户名为保留字（`admin`、`support`、`official`、`root`、`system`）时禁止自助注册 / 自助改名（`1017`）；系统自举的 `admin` 例外。

---

## 4. 错误码全集

`code` 千位段 ↔ HTTP 状态码固定对应；新增码先改本节。

### 1xxx · HTTP 400 · 参数与业务规则（可展示 `message`）

| code | 含义 |
|---|---|
| 1001 | 参数缺失或格式错误（含必填项为空；管理员角色列表为空、范围越界等） |
| 1002 | 金额非法（写请求须为正整数；≤0 或超上限） |
| 1003 | 业务日期非法（格式错 / 早于账本创建日 / 晚于今天） |
| 1004 | 文本超长或数量超限（§3 限长表） |
| 1005 | 枚举值非法，或该业务类型不支持该操作 |
| 1006 | 关联对象不存在或不属于当前账本，或已停用（类别/账户/资产/负债/标签/归属人/计划） |
| 1007 | 调拨账户组合非法（转出/转入缺失、相同，或非账户侧不应填） |
| 1008 | 期初 / 余额调整约束不满足（方向列须恰有其一、调整必填原因） |
| 1009 | 本息校验失败（`amount=principal+interest`、本金≤剩余本金、不得为负） |
| 1010 | 退款规则不满足（累计退款超原单净额；原单非支出 / 已删除 / 被改低；类别被改） |
| 1011 | 资产规则不满足（追加买入；提取笔数超剩余或不大于 0；成本为 0） |
| 1012 | 类别 / 标签规则不满足（重名、跨方向、父不存在、层级超 3） |
| 1013 | 计划 / 预设 / 待办参数不合法（目标键不合法、空字段名、游标越界、清空金额等） |
| 1014 | 预算参数不合法（金额<0、`periodKey` 格式、类别与方向不符） |
| 1015 | 成员 / 角色 / 邀请参数不合法（角色不存在；preset 为非法档位；改 owner 档位） |
| 1016 | 角色权限矩阵修改不合法（非可开关 8 项；给 auditor 置 1） |
| 1017 | 用户输入不合法（用户名格式 / 保留字 / 改名次数用完 / 密码强度 / 手机号格式 / 邀请码格式） |
| 1018 | 筛选 / 分页 / 排序参数不合法 |
| 1019 | 记录不可变字段被修改（`businessType` 不可改；类型记错请删除重记） |
| 1020 | 必填快照字段缺失（如收入/支出/退款缺 `categoryId`；提取缺收款账户） |
| 1030 | 注册邀请渠道未开放或与参数不匹配 |
| 1031 | 系统配置键不允许修改或值类型/范围非法 |
| 1032 | 导入文件无法解析（格式不支持 / 无表头 / 密码错误 / 超过 10MB 或 5000 行） |

### 2xxx · HTTP 401 · 登录与凭证

| code | 含义 |
|---|---|
| 2001 | 未登录或登录凭证无效 |
| 2002 | 登录已过期，请重新登录 |
| 2003 | 登录态已失效（`token_version` 变化：被禁用 / 换绑 / 凭证重置） |
| 2004 | 用户名或密码错误（**统一文案**：不存在 / 密码错 / 已停用） |
| 2005 | 验证码错误或已过期 |
| 2006 | 登录会话已过期，请重新发起微信授权 |
| 2007 | 图形验证码错误或已过期 |

### 3xxx · HTTP 403 · 无权限或状态禁止

| code | 含义 |
|---|---|
| 3001 | 无系统权限（缺 `scope='system'` 权限码） |
| 3002 | 该微信已绑定其他账号 |
| 3003 | 账号尚未开通（未受邀或注册未开放） |
| 3004 | 该登录方式已停用 |
| 3005 | 账号已停用 |
| 3006 | 无账本权限（缺对应账本权限点） |
| 3007 | 该操作仅账本创建者可用 |
| 3008 | 账本已归档，只读不可写 |
| 3009 | 系统角色已锁定，不可删除或改权限集 |
| 3010 | 不能停用自己 |
| 3011 | 不能取消自己的管理员角色 |
| 3012 | 最后一个管理员不可停用或降级 |
| 3013 | 不能移除账本创建者或修改其角色档位 |
| 3014 | 无权处理该条邀请 |
| 3015 | 账本创建者不能退出，请先转让创建者 |

### 4xxx · HTTP 404 · 不存在（不暴露存在性）

| code | 含义 |
|---|---|
| 4001 | 账本不存在或不可访问（非成员一律此码） |
| 4002 | 流水不存在、不在当前账本，或该逻辑单已无当前有效记录 |
| 4003 | 账户不存在 |
| 4004 | 资产不存在 |
| 4005 | 负债不存在 |
| 4006 | 类别或标签不存在 |
| 4007 | 计划、预设或待办不存在 |
| 4008 | 成员或账本邀请不存在 |
| 4009 | 用户不存在 |
| 4010 | 注册邀请不存在或不可见 |
| 4011 | 类别模板不存在 |

### 5xxx · HTTP 409 · 状态冲突 / 并发

| code | 含义 |
|---|---|
| 5001 | 数据已被其他操作修改，请刷新重试（CAS / 并发冲突） |
| 5002 | 唯一性冲突（同类目同名 / 同目标预设 / 同被邀请人已有待处理邀请） |
| 5003 | 账本邀请已失效（已接受 / 已撤销 / 已过期） |
| 5004 | 待办状态不允许该操作（已确认 / 已跳过 / 已删除 / 已冻结） |
| 5005 | 计划当前状态不允许该操作（已结束 / 未暂停 / 已暂停） |
| 5006 | 账户余额不为 0，不能删除 |
| 5007 | 该账户已有有效期初流水 |
| 5008 | 资产已无剩余笔数或已结束 |
| 5009 | 成员已加入该账本或已被移除 |
| 5010 | 注册邀请已失效、已撤销或名额已用完 |
| 5011 | 用户名或手机号已被占用 |

### 6xxx · HTTP 429 · 频控

| code | 含义 |
|---|---|
| 6001 | 短信发送过于频繁（同号间隔 60s） |
| 6002 | 该手机号今日短信次数已达上限 |
| 6003 | 当前网络短信请求过多（同 IP） |
| 6004 | 登录尝试过于频繁，请稍后再试（密码登录限速） |
| 6005 | 短信服务今日已达上限 |
| 6006 | 请求过于频繁 |

### 9xxx · HTTP 500 / 502 / 503

| code | 含义 |
|---|---|
| 9001 | 服务内部错误（500） |
| 9002 | 微信登录服务异常（502） |
| 9003 | 短信服务异常（502） |
| 9004 | 服务暂不可用（503） |

---

## 5. 幂等与并发

- **V1 不做服务端幂等键**（记一笔弱网连点由前端按钮置灰 + 成功后刷新；`record` append-only 重复提交会产生重复账，P1 再加 `X-Request-Id`）。
- 状态迁移统一 **CAS**（`UPDATE ... WHERE 状态=旧值`，影响 0 行 → `5001`）；唯一键冲突 → `5002` / `5011`。
- 计数在事务内实时查（管理员下限、退款累计、待办活跃唯一、预算唯一）。
- 归档账本拒绝一切写操作（`3008`），读与链校验仍可用。

---

## 6. 公共视图对象（被各域文档引用）

只列跨文件复用的骨架，完整字段以各域文档为准。

**`MeView`**
```json
{
  "id": "01J...", "username": "user_12345678", "nickname": "小明",
  "status": "active", "registerSource": "invite",
  "roles": ["ROLE_NORMAL"], "isAdmin": false,
  "systemPermissions": ["ledger.create"],
  "hasPassword": false,
  "identities": [{ "provider": "miniapp", "verified": true, "allowLogin": true }],
  "prefs": { "openReversalChainOnTap": false },
  "createdAt": 1766121600000, "activatedAt": 1766121600000
}
```
`systemPermissions`：按当前系统角色聚合的 `scope='system'` 权限码（`isAdmin` 时返回全部系统权限码）。

**`RecordView`**（一条物理流水；列表接口返回的是当前有效态行）
```json
{
  "id": "01J...", "ledgerId": "01J...", "seq": 42,
  "businessType": "expense", "recordRole": "normal",
  "logicalRecordId": "01J...", "operationId": "01J...",
  "reversalOf": null, "refundOf": null,
  "amount": 12000, "principalAmount": null, "interestAmount": null,
  "businessDate": "2026-12-19", "createdAt": 1766121600000,
  "actorUserId": "01J...", "actorName": "小明",
  "ownerUserId": null, "ownerName": null,
  "categoryId": "01J...", "categoryName": "外卖", "categoryPath": "餐饮/外卖",
  "tags": [{ "id": "01J...", "name": "加班" }],
  "fromAccount": { "id": "01J...", "name": "招行卡", "tailNo": "1234" },
  "toAccount": null,
  "assetId": null, "assetName": null, "units": null,
  "liabilityId": null, "liabilityName": null,
  "transferKind": null, "openingKind": null,
  "remark": "午饭", "specialFlag": null,
  "planId": null, "planDirection": null, "occurrenceNo": null, "periodNo": null
}
```

**`Page<T>`**：`{ "items": [], "total": 0, "page": 1, "size": 20, "hasMore": false }`。

**`CategoryView`**（树形，节点字段）：`{ id, direction, parentId, name, color, sortOrder, status, children: [] }`。

**`TagView`**：`{ id, name, color }`。

---

## 7. 与需求 / 表设计的对应

| 关注点 | 契约落点 |
|---|---|
| 快照限长、双账户方向、六类业务类型、冲红 / 更正日期规则 | [records.md](records.md)、§3、§4（1004/1007/1019/1020） |
| 退款累计限额、原单保护、类别继承 | [records.md](records.md) §1.2、`1010` |
| 资产只卖不买、提取两笔 + 投资亏损标记 | [master.md](master.md) §4.5、`1011` |
| 负债登记两种模式、本息三口径、本金≤剩余 | [master.md](master.md) §4.6、[records.md](records.md) §1.3、`1009` |
| 每系列唯一待办、预设 / 继承 / 清空、暂停顺延 | [plan-budget.md](plan-budget.md) §1–§3 |
| 统计口径（支出=expense−refund、全额 / 会计切换、投资亏损单列、预算实际全额） | [stats.md](stats.md) |
| 计划 / 预算变更不写事件、审计页不可见 | [stats.md](stats.md) §2（events 只含配置层） |
| 两维度权限、管理员自举 / 下限 / 密码登录 | [auth.md](auth.md)、[admin.md](admin.md)、[ledger.md](ledger.md) |
| 登录判定沿用 daily | [auth.md](auth.md) §1 |
| 微信 / 支付宝账单手动导入（预览 / 批量改 / 入账 / 去重 / 规则） | [import.md](import.md) |

> 发现契约与需求 / schema 冲突时：以需求为准改契约与 schema，再改代码；三者版本号同步递增。
