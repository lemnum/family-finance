# API · admin（平台管理端）

> 总则见 [README.md](README.md)。本文件 14 个接口，全部要求 **登录 + `scope='system'` 权限点**（`is_super` 短路）。
> 所有写操作写 `sys_admin_log`（append-only）。平台管理员**不因此获得任何账本权限**。

## 0. 权限点对照

| 能力 | 权限点 | 说明 |
|---|---|---|
| 查看概览 | `admin.overview` | 管理端首页数字（用户 / 账本 / 今日短信 / 可用邀请） |
| 查用户 | `user.view` | 列表 / 详情 |
| 启停账号 | `user.disable` | `active ↔ disabled` |
| 角色分配 | `user.role.assign` | 全量替换系统角色 |
| 覆盖用户能力 | `user.capability.override` | `sys_user_capability` |
| 查看系统配置 | `config.read` | |
| 注册开关与邀请参数 | `config.registration.write` | `registration_*` 键 |
| 短信频控 | `config.sms.write` | `sms_*` 键 |
| 注册邀请管理 | `invite.manage` | 生成 / 列表 / 撤销 |
| 查看系统审计日志 | `admin.log.view` | `sys_admin_log` |
| 账本角色模板维护 | `ledger.role.template` | 模板层，只影响之后新建的账本 |

## 1. 视图

**`AdminUserRow`**
```json
{ "id": "01J...", "username": "admin", "nickname": "", "status": "active",
  "registerSource": "admin", "roles": ["ROLE_ADMIN"], "isAdmin": true,
  "registeredAt": 1766121600000, "activatedAt": 1766121600000, "lastLoginAt": 1766121600000 }
```

**`AdminUserDetail`** = `AdminUserRow` + `{ "identities": [{ "provider": "password", "verified": true, "allowLogin": true, "lastLoginAt": 1766121600000 }], "capabilities": [{ "capCode": "max_ledgers", "capValue": -1 }], "isSelf": false, "isLastActiveAdmin": false }`

**`AdminConfigItem`**：`{ "key": "registration_open", "value": "false", "valueType": "bool", "remark": "...", "updatedByUserId": null, "updatedAt": 1766121600000, "editableBy": ["config.registration.write"] }`

**`RegistrationInviteView`**：`{ "id", "code", "channel": "code", "targetValue": null, "maxUses": 1, "usedCount": 0, "remainingUses": 1, "status": "pending", "expired": false, "usable": true, "expireAt": 1766208000000, "createdByUserId": "01J...", "createdAt": 1766121600000 }`（`expired` / `usable` 由服务端现算：`usable = status='pending' && expireAt > now && usedCount < maxUses`，前端据此决定是否画「撤销」）

**`AdminLogView`**：`{ "id", "operatorUserId", "targetType", "targetId", "action", "before": {}, "after": {}, "requestId": null, "createdAt" }`（`before/after` 为任意 JSON：改状态 / 改配置为对象，改角色为角色码数组，可能为 null）

**`RoleTemplateView`**：`{ "roleCode": "maintainer", "roleName": "维护者", "isBuiltin": true, "sortOrder": 10, "permissions": [{ "permCode": "record.write", "allow": true }] }`（只含 8 个可开关项）

---

## 1.5 概览

### 1.5.1 `GET /api/admin/overview`

- 权限：`系统: admin.overview`
- 响应：
  ```json
  { "userCount": 12, "activeUserCount": 11, "disabledUserCount": 1, "todayNewUsers": 2,
    "ledgerCount": 5, "ledgerMemberCount": 9, "todaySmsCount": 7, "usableInviteCount": 3 }
  ```
- 规则：「今日」按服务器时区自然日计算；`todaySmsCount` 只统计 `sms_send_log.result='ok'`；
  `usableInviteCount` 统计未撤销、未过期、未用完的注册邀请；不做写操作、不写审计。
- 管理端首页只调这一个接口，五个二级页才各自调对应列表接口。

---

## 2. 用户与角色

### 2.1 `GET /api/admin/users`

- 权限：`系统: user.view`
- 查询：`keyword?`（username / nickname 模糊）、`status?`（`pending|active|disabled`）、`roleCode?`、`page`、`size`
- 响应：`Page<AdminUserRow>`；按 `registeredAt DESC, id DESC`。
- 规则：仅 `deleted_seq=0` 的用户。

### 2.2 `GET /api/admin/users/{userId}`

- 权限：`系统: user.view`
- 响应：`AdminUserDetail`
- 错误：`4009` 用户不存在。
- 规则：`isSelf = (userId == 当前用户)`；`isLastActiveAdmin = 该用户当前是 active 且是唯一持 ROLE_ADMIN 的 active 用户`（前端置灰用，服务端仍复算）。

### 2.3 `PATCH /api/admin/users/{userId}/status`

- 权限：`系统: user.disable`
- 请求：`{ "status": "active" | "disabled" }`
- 响应：`AdminUserDetail`
- 错误 / 规则（顺序固定）：
  1. 目标账号 `pending` → `5001`（只能启停 active/disabled）；
  2. 目标状态 = 当前状态 → 幂等返回详情，不写审计；
  3. `disabled` 时：`userId == 操作者` → `403/3010`「不能停用自己」；
  4. `disabled` 时：目标持 `ROLE_ADMIN` 且 active 且 **active 管理员数 ≤ 1** → `403/3012`；
  5. CAS 更新 `status`（`WHERE status=旧值`，影响 0 行 → `409/5001`）；禁用 / 解禁均 `token_version + 1`（旧 token 立即失效，解禁后须重新登录）；
  6. 审计 `sys_admin_log(action='user.status.update', targetType='user', before/after={status})`。

### 2.4 `PUT /api/admin/users/{userId}/roles`

- 权限：`系统: user.role.assign`
- 请求：`{ "roleCodes": ["ROLE_ADMIN", "ROLE_NORMAL"] }`
- 响应：`AdminUserDetail`
- 错误 / 规则：
  - 角色码不存在 → `1015`；空数组 → `1001`「至少要给这个账号留一个角色」；
  - 操作者给自己且去掉了 `ROLE_ADMIN` → `403/3011`「不能取消自己的管理员角色」；
  - 目标是最后一个 active 管理员且新集合不含 `ROLE_ADMIN` → `403/3012`；
  - 与当前集合相同 → 幂等返回，不写审计；
  - **全量替换**：删掉的多余角色行置 `deleted_seq>0`、新增的插行（同事务）；
  - 审计 `user.role.update`（before/after = 角色码数组）。
  - 注意：同时去掉 `ROLE_ADMIN` 与全部角色由「空数组」规则先拦；`ROLE_NORMAL` 不是必选（管理员可只留一个角色）。

### 2.5 `PUT /api/admin/users/{userId}/capabilities`

- 权限：`系统：user.capability.override`
- 请求：`{ "items": [{ "capCode": "max_ledgers", "capValue": -1 }] }`
- 响应：`AdminUserDetail`
- 规则：`capCode` 白名单 `{ max_ledgers }`（未知 → `1005`）；`capValue` 为整数（`-1` 表示不限）；对每项 upsert `sys_user_capability`（覆盖、不逻辑删除）；审计 `user.capability.update`。空 `items` 合法（无操作）。
- 注：V1 无配额逻辑消费 `max_ledgers`，结构先备。

---

## 3. 系统配置

### 3.1 `GET /api/admin/config`

- 权限：`系统: config.read`
- 响应：`AdminConfigItem[]`（按 `config_key` 升序），`editableBy` 列出可改该键的权限码（前端据此置灰）。

### 3.2 `PUT /api/admin/config/{configKey}`

- 权限（按键判定）：`registration_*` → `config.registration.write`；`sms_*` → `config.sms.write`
- 请求：`{ "value": "code,phone" }`（一律字符串，按 `value_type` 解析）
- 响应：`AdminConfigItem`
- 错误 / 规则：
  - 键不存在或不允许改 → `1031`；调用者无该键对应权限 → `403/3001`；
  - 校验（失败 `1031`）：
    | 键 | 类型 | 约束 |
    |---|---|---|
    | `registration_open` | bool | `"true"` / `"false"` |
    | `registration_invite_channels` | string | 逗号分隔，非空，元素 ⊆ `{code, phone}`，去重 |
    | `registration_invite_ttl_hours` | int | 1–720 |
    | `registration_invite_max_uses` | int | 1–50 |
    | `sms_interval_seconds` | int | 1–600 |
    | `sms_daily_per_phone` | int | 1–100 |
    | `sms_hourly_per_ip` | int | 1–1000 |
    | `sms_daily_total_alert` | int | 1–100000 |
  - 写 `system_config`（`updated_by_user_id`、`updated_at`）；审计 `config.write`（before/after `{key, value}`）。

---

## 4. 注册邀请（平台级，与账本邀请无关）

### 4.1 `GET /api/admin/registration-invites`

- 权限：`系统: invite.manage`
- 查询：`status?`（`pending|revoked|all`，默认 `all`）、`channel?`、`page`、`size`
- 响应：`Page<RegistrationInviteView>`；按 `createdAt DESC`；`expired = expireAt <= now`、`usable` 均现算，不落库。

### 4.2 `POST /api/admin/registration-invites`

- 权限：`系统: invite.manage`
- 请求：`{ "channel": "code", "targetValue": null, "ttlHours": 24, "maxUses": 1 }`
- 响应：`RegistrationInviteView`（201 语义仍返回 `200` + 包装）
- 错误 / 规则：
  - `channel` 不在 `registration_invite_channels` 配置内 → `1030`「该邀请方式暂未开放」（配置缺省按 `code,phone`；V4 迁移把线上默认值由 `code` 补成 `code,phone`）；
  - `channel='phone'` 时 `targetValue` 必填且为 11 位手机号（否则 `1017`）；`channel='code'` 时 `targetValue` 必须为空（否则 `1030`）；
  - `ttlHours` 缺省读配置 `registration_invite_ttl_hours`，范围 1–720；`maxUses` 缺省读配置，范围 1–50（越界 `1001`）；
  - 生成 8 位邀请码（字符集 `23456789ABCDEFGHJKMNPQRSTUVWXYZ`，无 `0O1IL`；撞唯一键重试 ≤5）；`status='pending'`；
  - 审计 `invite.create`。

### 4.3 `POST /api/admin/registration-invites/{inviteId}/revoke`

- 权限：`系统: invite.manage`
- 响应：`RegistrationInviteView`
- 错误：`4010` 不存在；`5010` 已撤销或已用完（不可撤销）。
- 规则：CAS `pending → revoked`；不物理删除；审计 `invite.revoke`。

---

## 5. 系统审计日志

### 5.1 `GET /api/admin/admin-logs`

- 权限：`系统: admin.log.view`
- 查询：`targetType?`、`targetId?`、`operatorUserId?`、`from?`、`to?`（毫秒）、`page`、`size`
- 响应：`Page<AdminLogView>`；按 `createdAt DESC, id DESC`。
- 规则：只读 `sys_admin_log`（append-only）；不返回任何账本流水或账本事件。

---

## 6. 账本角色模板（模板层）

### 6.1 `GET /api/admin/ledger-role-templates`

- 权限：`系统: ledger.role.template`
- 响应：`{ "roles": [RoleTemplateView, ...] }`（按 `sortOrder` 升序；每角色 8 个可开关权限点，未配置按 0/缺省读模板行——种子已含 16 行）。

### 6.2 `PUT /api/admin/ledger-role-templates/{roleCode}/permissions/{permCode}`

- 权限：`系统: ledger.role.template`
- 请求：`{ "allow": 0 }`（0/1）
- 响应：`RoleTemplateView`（更新后的该角色）
- 错误 / 规则：
  - `roleCode` 不在模板 → `1015`；`permCode` 不在可开关 8 项 → `1016`；`auditor` 置 1 → `1016`；
  - 只改模板层：**不回溯已建账本**（实例层独立，不回读模板）；只影响之后新建的账本；
  - 写 `ledger_role_template_permission.allow / updated_by_user_id / updated_at`；审计 `sys_admin_log(action='ledger_role_template.write', targetType='ledger_role_template', targetId=roleCode, before/after={permCode, allow})`；
  - 不写任何 `ledger_event`（平台侧动作）。
