# API · ledger（账本 / 成员 / 角色矩阵 / 账本邀请）

> 总则见 [README.md](README.md)。本文件 18 个接口。
> 约定：`/api/ledgers/{ledgerId}/**` 一律先过 L2（是 active 成员，否则 `404/4001`；归档后写 → `403/3008`）。
> 权限记号：`账本: 成员` = 任意 active 成员；`仅 owner` = 创建者专属（`ledger.owner_member_id == myMember.id`）。

## 0. 视图

**`LedgerView`**
```json
{
  "id": "01J...", "name": "我们家", "currency": "CNY", "status": "active",
  "archivedAt": null, "createdAt": 1766121600000, "updatedAt": 1766121600000,
  "ownerMemberId": "01J...", "createdByUserId": "01J...",
  "memberCount": 3, "myRoleCode": "maintainer", "isOwner": true,
  "permissions": ["record.write", "plan.write", "budget.write", "asset.write",
                  "liability.write", "tag.write", "category.write", "account.write",
                  "member.invite", "member.remove", "member.role.write",
                  "role.permission.write", "ledger.settings.write"]
}
```
`permissions` = 当前用户在该账本的有效权限码：owner 返回全部 13 个；非 owner 返回 `ledger_role_permission.allow=1` 的项（仅 8 个可开关项）。`myRoleCode` 为成员档位（owner 默认 `maintainer`）。

**`MemberView`**：`{ "id", "userId", "username", "nickname", "roleCode", "roleName", "isOwner", "status", "joinedAt", "removedAt": null, "remark": null, "canRemove": false, "canRemark": false }`（`remark` 仅 owner 可见，其余人恒 `null`；`canRemove` / `canRemark` 由服务端按「当前查看者是 owner、目标非 owner、目标 active、账本未归档」计算，前端据此决定是否显示移除 / 备注按钮）。

**`LedgerRoleView`**：`{ "roleCode": "maintainer", "roleName": "维护者", "isBuiltin": true, "sortOrder": 10, "permissions": [{ "permCode": "record.write", "allow": true }] }`（固定 8 个可开关项）

**`LedgerInviteView`**：`{ "id", "ledgerId", "inviteeType": "phone", "inviteeValue": "138****8000", "presetRoleCode": "auditor", "presetRoleName": "审计者", "remark": null, "status": "pending", "expired": false, "expireAt": 1766726400000, "createdAt": 1766121600000, "acceptedAt": null, "acceptedMemberId": null }`（owner 列表里 `inviteeValue` 原样返回；`inviteeType='username'` 时总是小写）

**`MyLedgerInviteView`**：`{ "id", "ledgerId", "ledgerName": "我们家", "inviterName": "小明", "presetRoleCode": "auditor", "presetRoleName": "审计者", "status": "pending", "expireAt": 1766726400000, "createdAt": 1766121600000 }`（不含 `remark`：owner 对成员的私称不对受邀人暴露）

---

## 1. 账本

### 1.1 `GET /api/ledgers`

- 鉴权：登录。
- 响应：`LedgerView[]`（我作为 active 成员的全部账本，含已归档；按 `createdAt ASC`）。
- 规则：无账本返回 `[]`（前端引导建账）。

### 1.2 `POST /api/ledgers`

- 鉴权：登录；权限：`系统: ledger.create`（`ROLE_NORMAL` / `ROLE_ADMIN` 默认有）。
- 请求：`{ "name": "我们家", "currency": "CNY", "templateKey": "family_default" }`（`currency` 缺省 `CNY`，V1 只接受 `CNY`；`templateKey` 可选）
- 响应：`LedgerView`（`isOwner=true`，`permissions` 全 13 项）
- 错误：`1004` 名称 >32 字；`4011` `templateKey` 不存在；`1017` `currency` 非 `CNY`（或币种格式非法）。
- 同事务（见 domain §4.2 / schema §6）：插 `ledger(chain_head_seq=0, chain_head_hash=SHA256(utf8(id)), owner_member_id=null)` → 插 owner `ledger_member(role_code='maintainer', status='active')` → 回填 `owner_member_id` → 从 `ledger_role_template` / `ledger_role_template_permission` 整份拷贝 `ledger_role` / `ledger_role_permission` → 若带 `templateKey` 则把 `category_template` 整树复制为 `category`（同级同名跳过）→ 写 `ledger_event(action='member.join')`。

### 1.3 `GET /api/ledgers/{ledgerId}`

- 权限：`账本: 成员`
- 响应：`LedgerView`

### 1.4 `PATCH /api/ledgers/{ledgerId}`

- 权限：`仅 owner`（`ledger.settings.write`）
- 请求：`{ "name": "新名字" }`
- 响应：`LedgerView`
- 错误：`1004` 名称超长；请求带 `currency` 且与当前不同 → `1019`（V1 币种不可改）；归档 → `403/3008`。
- 规则：写 `ledger_event(action='ledger.settings.write', targetType='ledger', targetId=ledgerId, before/after={name})`。

### 1.5 `POST /api/ledgers/{ledgerId}/archive`

- 权限：`仅 owner`（`ledger.settings.write`）
- 请求：空体。
- 响应：`LedgerView`
- 规则：`active → archived`（`archived_at`、`archived_by_user_id`）；**不可逆**（无取消归档）；已归档时幂等返回当前视图、不重复写事件；写 `ledger_event(ledger.settings.write, before={status:'active'}, after={status:'archived'})`。归档后该账本所有写接口 `403/3008`，读与链校验仍可用。

---

## 2. 成员

### 2.1 `GET /api/ledgers/{ledgerId}/members`

- 权限：`账本: 成员`
- 查询：`status?`（`active|removed|all`，默认 `active`）
- 响应：`MemberView[]`（按 `joinedAt ASC`）
- 规则：`removed` 行仅 owner 可见，非 owner 传 `status=removed|all` → `403/3007`。

### 2.2 `PATCH /api/ledgers/{ledgerId}/members/{memberId}`

- 权限：`仅 owner`（`member.role.write`）
- 请求：`{ "roleCode": "auditor" }`
- 响应：`MemberView`
- 错误：`4008` 成员不存在；`3013` 目标是 owner（创建者不占角色、不可改档位）；`1015` 角色不在本账本 `ledger_role`；归档 `3008`。
- 规则：仅 `status='active'` 的成员可改；写 `ledger_event(member.role.write, targetType='ledger_member', targetId=memberId, before={roleCode}, after={roleCode})`。

### 2.3 `DELETE /api/ledgers/{ledgerId}/members/{memberId}`

- 权限：`仅 owner`（`member.remove`）
- 响应：`200 { "code": 0, "message": "ok", "data": null }`
- 错误：`4008` 不存在；`3013` 目标是 owner（不能移除创建者）；`5009` 已被移除。
- 规则：CAS `status='active' → 'removed'`，写 `removed_at`、`removed_by_user_id`、`deleted_seq = 删除时刻`、`deleted_at`；写 `ledger_event(member.remove)`；被移除者历史流水快照（`actor_name_snapshot` 等）不变；其登录态不受影响（只是不再能访问该账本 → `4001`）。

### 2.4 `PUT /api/ledgers/{ledgerId}/members/{memberId}/remark`

- 权限：`仅 owner`
- 请求：`{ "remark": "孩子爸" }`（trim 后为空串或 `null` = 清除，落库 `NULL`）
- 响应：`MemberView`（`remark` 为更新后的值）
- 错误：`1004` 备注 >20 字；`1015` 目标为创建者本人（创建者无需备注）；`4008` 成员不存在或已移除；归档 `3008`。
- 规则：只改 `ledger_member.remark`（仅 owner 可见的私称）；**不写 `ledger_event`**（备注是创建者私有记忆，事件全员可见）；不写系统日志。

### 2.5 `POST /api/ledgers/{ledgerId}/leave`

- 权限：`账本: 成员`（任意 active 成员）
- 请求：空体。
- 响应：`200 { "code": 0, "message": "ok", "data": null }`
- 错误：`3015` 创建者不能退出，请先转让创建者；`4001` 非成员 / 已退出；`5009` 并发重复退出。
- 规则：**归档账本也允许退出**（退出是账号权利，不是写业务数据）；CAS `status='active' → 'removed'`，写 `removed_at`、`removed_by_user_id = 自己`、`deleted_seq = now`、`deleted_at`；写 `ledger_event(member.leave, targetType='ledger_member', before={status:'active'}, after={status:'removed'})`；退出后访问该账本一律 `404/4001`，历史流水快照不变，需 owner 重新邀请才能回来。

### 2.6 `POST /api/ledgers/{ledgerId}/transfer-owner`

- 权限：`仅 owner`
- 请求：`{ "targetMemberId": "01J..." }`
- 响应：`LedgerView`（**操作者本人**转让后的视图：`isOwner=false`、`myRoleCode` 仍为 `maintainer`）
- 错误：`1001` `targetMemberId` 缺失；`4008` 目标不存在或已移除；`1015` 转给自己，或目标档位不是 `maintainer`（审计者不能接任创建者，避免「owner + 只读档位」矛盾态）；`3007` 非 owner；`5009` 并发冲突；归档 `3008`。
- 规则：一条 CAS `UPDATE ledger SET owner_member_id=? WHERE id=? AND owner_member_id=旧值`；**不改任何成员的 `role_code`**（旧 owner 保留 `maintainer` 档位，成为普通维护者）；写 `ledger_event(member.transfer_owner, targetType='ledger', targetId=ledgerId, before/after={ownerMemberId})`；创建者始终唯一。

---

## 3. 角色与权限矩阵（账本实例）

### 3.1 `GET /api/ledgers/{ledgerId}/roles`

- 权限：`账本: 成员`
- 响应：`{ "roles": [LedgerRoleView, ...] }`（按 `sortOrder ASC`；只含 8 个可开关权限点）
- 规则：只读实例层 `ledger_role` / `ledger_role_permission`，不回读模板。

### 3.2 `PUT /api/ledgers/{ledgerId}/roles/{roleCode}/permissions/{permCode}`

- 权限：`仅 owner`（`role.permission.write`）
- 请求：`{ "allow": 1 }`（0/1）
- 响应：`LedgerRoleView`（更新后的该角色）
- 错误 / 规则：
  - `roleCode` 不在本账本 `ledger_role` → `1015`；
  - `permCode` 不在可开关 8 项（`SWITCHABLE_LEDGER_PERMS`）→ `1016`；给 `auditor` 置 1 → `1016`；
  - 同步改 `ledger_role_permission.allow / updated_by_user_id / updated_at`；写 `ledger_event(action='role.permission.write', targetType='ledger_role_permission', targetId=id, before/after={roleCode, permCode, allow})`；
  - 不允许删除行；归档 → `3008`；只影响本账本，不影响模板与其他账本。

---

## 4. 账本邀请

### 4.1 `POST /api/ledgers/{ledgerId}/invites`

- 权限：`仅 owner`（`member.invite`）
- 请求：`{ "inviteeType": "phone", "inviteeValue": "13800138000", "presetRoleCode": "maintainer", "ttlHours": 168, "remark": "二叔" }`
- 响应：`LedgerInviteView`
- 错误 / 规则：
  - `inviteeType ∈ {phone, username}`；`phone` 须 11 位，`username` 转小写；格式错 → `1017`；
  - `presetRoleCode` 必须是本账本 `ledger_role.role_code`（`maintainer` / `auditor`）→ 否则 `1015`；**不能邀请为 owner**（owner 只能通过 2.6 转让）；
  - `ttlHours` 缺省 168（7 天），范围 1–720 → 越界 `1001`；
  - `remark` 选填（成员备注，≤20 字，trim 后空串等同未填）→ 超长 `1004`；只落 `ledger_invite.remark`，**不写入 `member.invite` 事件负载**（私称不泄露给全员可见事件）；受邀人接受时写入 `ledger_member.remark`；
  - 同一账本、同一被邀请人已有 `pending` 且未删除 → `5002`；
  - `invitee_user_id`：若 `phone` 命中已注册的 `phone` 凭证、或 `username` 命中 `sys_user.username`，回填；否则为空（等对方注册后按值匹配，见 4.4）；
  - 写 `ledger_event(action='member.invite', targetType='ledger_invite', targetId=id)`；归档 `3008`。

### 4.2 `GET /api/ledgers/{ledgerId}/invites`

- 权限：`仅 owner`（`member.invite`）
- 查询：`status?`（`pending|accepted|expired|revoked|all`，默认 `all`）
- 响应：`LedgerInviteView[]`（按 `createdAt DESC`；`expired` 由 `expire_at <= now` 现算；过期不改库状态，列表按 `status=expired` 过滤时按现算结果）
- 规则：非 owner → `403/3007`。

### 4.3 `POST /api/ledgers/{ledgerId}/invites/{inviteId}/revoke`

- 权限：`仅 owner`（`member.invite`）
- 响应：`LedgerInviteView`
- 错误：`4008` 邀请不存在；`5003` 非 `pending`（已接受 / 已过期 / 已撤销）。
- 规则：CAS `pending → revoked`；写 `ledger_event(action='member.invite.revoke', targetType='ledger_invite', targetId=inviteId)`。

### 4.4 `GET /api/me/ledger-invites`

- 鉴权：登录（任意用户）。
- 响应：`MyLedgerInviteView[]`（仅 `status='pending'` 且未过期，按 `expireAt ASC`；不含 `remark`，owner 私称不对受邀人暴露）
- 匹配规则：`invitee_type='username'` 且 `invitee_value = lower(我的 username)`，或 `invitee_type='phone'` 且 `invitee_value` ∈ 我的有效 `phone` 凭证（`allow_login=1, deleted_seq=0`）或 `invitee_user_id = 我`。仅返回我尚未加入的账本的邀请。

### 4.5 `POST /api/me/ledger-invites/{inviteId}/accept`

- 鉴权：登录。
- 响应：`{ "member": MemberView, "ledger": LedgerView }`
- 错误：`4008` 邀请不存在；`3014` 邀请不是发给我的；`5003` 已接受 / 已过期 / 已撤销；`5009` 已是该账本成员。
- 规则（同事务）：
  1. CAS `ledger_invite.status: pending → accepted`（`expired` 现算，过期 → `5003`）；
  2. 插 `ledger_member(role_code=preset_role_code, status='active', invited_by_user_id=invite.created_by_user_id, invite_id=invite.id, remark=invite.remark)`；
  3. 回填 `accepted_at`、`accepted_member_id`；
  4. 写 `ledger_event(action='member.join', targetType='ledger_member', targetId=member.id)`。
  - 账本已归档仍可接受？——归档仍可加成员（只读成员），不做禁止；`ledger.status` 原样。
