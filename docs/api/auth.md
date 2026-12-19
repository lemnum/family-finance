# API · auth（登录 / 注册 / 当前用户）

> 总则（包装、鉴权、错误码、限长）见 [README.md](README.md)。本文件 10 个接口。
> 登录判定顺序沿用 daily：微信静默 → 凭证命中 / unionid 回挂 / 都没有走手机号；准入只由「注册邀请 / 注册开关」控制。
> 错误码只列本域特有的；`1001/1004/6xxx` 等通用码不重复解释。

## 0. 通用约定

- 手机号：11 位中国大陆号码；`username` 统一转小写。
- 验证码：6 位数字，存哈希，5 分钟有效，错 5 次作废；同一 `(phone, scene)` 只认最新一条。
- 频控（读 `system_config`）：同号 60s 1 条、同号 24h ≤5、同 IP 1h ≤10、全站日 ≤500 告警；密码登录按「用户名 + IP」进程内限速。
- 新用户默认：`username = user_` + 8 位随机数字（冲突重试 ≤3 次），`nickname = ""`，`status='active'`，`register_source='invite'`（或注册开关开启时的 `'self'`），系统角色 `ROLE_NORMAL`。
- 图形验证按 `captchaId + captchaCode` 校验；`captchaId` 5 分钟有效、一次作废。

---

## 1. 登录主流程（服务端判定）

```
静默登录（POST /login/silent）
  code → 微信 jscode2session → openid, unionid(可空)
  identifier = appid + "_" + openid
  ├─ miniapp 凭证命中 → user：
  │    ├─ 有 wechat_union 凭证：相同 → 登录；不同 → 403/3002
  │    └─ 无 wechat_union 凭证：unionid 非空则补一条 → 登录
  │    （user.status = disabled → 403/3005；pending → 激活为 active 后登录）
  └─ 未命中：
       ├─ unionid 非空且 wechat_union 凭证存在 → 给该 user 补 miniapp 凭证 → 登录
       ├─ registration_open = true（应急开关）→ 建号 + miniapp 凭证 + ROLE_NORMAL → 登录
       └─ 否则 → 建 login_session(ticket, 10 分钟)，返回 { needPhone: true, ticket }
手机号（POST /login/sms，带 ticket 时把 miniapp 凭证补到新账号 / 老账号上）
  ├─ 号码已有 phone 凭证 → 校验验证码 → 状态检查 → 登录
  └─ 号码无凭证 → 必须有可用 phone 渠道注册邀请（否则 403/3003）→ 消费邀请 → 建号 → 登录
邀请码兑换（POST /invite/redeem，可带 ticket）
  → 校验 code → 消费注册邀请 → 建号（+ 有 ticket 则补 miniapp 凭证）→ 登录
密码登录（POST /login/password）→ 用户名 + 密码 → 登录（管理员与已设密码的用户）
```

---

## 2. 接口

### 2.1 `GET /api/auth/captcha`

- 鉴权：公开。
- 响应：`{ "captchaId": "01J...", "image": "data:image/svg+xml;base64,...", "expiresInSec": 300 }`
- 规则：进程内存储（`CaptchaStore`）；5 分钟过期；校验一次即作废。

### 2.2 `POST /api/auth/sms/send`

- 鉴权：公开。
- 请求：`{ "phone": "13800138000", "scene": "login", "ticket": "01J...?", "captchaId": "01J...", "captchaCode": "A1b2" }`
  - `scene ∈ {login, bind}`（`bind` 为绑定新手机号预留）；`ticket` 来自静默登录。
- 响应：`{ "sent": true, "expiresInSec": 300, "resendAfterSec": 60 }`
- 规则（顺序固定）：
  1. 图形验证失败 / 过期 → `2007`；手机号格式错 → `1017`；
  2. 闸门（不发短信的拒绝）：号码已有 phone 凭证且 `allow_login=false` → `3004`；所属账号 `disabled` → `3005`；号码未注册且无可用 `channel='phone'` 注册邀请、且 `registration_open=false` → `3003`；
  3. 频控：同号 60s → `429/6001`；同号日上限 → `6002`；同 IP 时上限 → `6003`；全站日上限 → `6005`；
  4. 生成验证码 → 存哈希 → 事务外调短信通道并写 `sms_send_log`（成功 `result='ok'` 带 `provider_msg_id`；失败 `result='fail'` 带服务商 `error_code`，验证码立即作废，返回 `502/9003`）。频控四道只统计 `result='ok'` 的发送，失败不占额度。通道由 `SMS_PROVIDER` 选：`log`（本地默认，验证码打日志）/ `aliyun`（阿里云短信认证，见 `docs/dev/sms.md`）。
- 未注册号码的校验：有 `channel='phone'` 且 `target_value=phone`、`status='pending'`、未过期、`used_count < max_uses` 的注册邀请即视为可用（多条取 `expire_at` 最早）。

### 2.3 `POST /api/auth/login/silent`

- 鉴权：公开。
- 请求：`{ "code": "wx.login 的 code" }`
- 响应（成功）：`{ "token": "...", "me": MeView }`
- 响应（需要手机号）：`{ "needPhone": true, "ticket": "01J..." }`
- 错误：`9002` 微信侧失败（重试一次仍失败）；`3002` 微信已绑定其他账号；`3005` 账号已停用；`3004` 该登录方式已停用（miniapp 凭证 `allow_login=false`）。
- 规则：见 §1；成功时更新 `last_login_at`（不阻塞响应语义）。

### 2.4 `POST /api/auth/login/sms`

- 鉴权：公开。
- 请求：`{ "phone": "13800138000", "code": "123456", "ticket": "01J...?" }`
- 响应：`{ "token": "...", "me": MeView, "isNewUser": false }`
- 错误：`2005` 验证码错 / 过期 / 已作废；`2006` 携带的 `ticket` 无效或过期；`3005` 账号停用；`3003` 新号无可用手机号注册邀请；`3002` 微信已绑定其他账号（带 ticket 时）。
- 规则：
  - 校验通过后 `sms_code.used_at` 置位（一次性）；
  - 带 `ticket` 时：老账号若已有一条 `miniapp` 凭证且与 ticket 的 openid 不同 → `3002`；相同 / 没有 → 绑定该 miniapp 凭证到本账号；新账号建号时同时写 `miniapp` 与 `phone` 凭证；
  - 新号建号：CAS 消费 `registration_invite`（`used_count+1` ≤ `max_uses`，写 `registration_invite_use`），`register_source='invite'`，授 `ROLE_NORMAL`；
  - `used_at` 置位失败 / 并发消费 → `5003`（invite 已被用）/ `2005`（验证码已被使用）。

### 2.5 `POST /api/auth/login/password`

- 鉴权：公开。
- 请求：`{ "username": "admin", "password": "..." }`
- 响应：`{ "token": "...", "me": MeView }`
- 错误：**一切失败统一 `401/2004`**（文案「用户名或密码错误」）；限速触发 `429/6004`。
- 规则（对齐 daily K38/K39）：
  - 用户名不存在时也对内置 `dummyCredential` 跑一次 PBKDF2（等耗，防时序枚举）；
  - 密码校验通过后才检查账号状态（`disabled` 同样返回 `2004`）；
  - 账号无 `password` 凭证 → `2004`；
  - 进程内限速（单实例前提），不锁账号。

### 2.6 `POST /api/auth/invite/redeem`

- 鉴权：公开。
- 请求：`{ "code": "ABCD2345", "ticket": "01J...?" }`
- 响应：`{ "token": "...", "me": MeView }`
- 错误：`1017` 码格式非法；`5010` 注册邀请已撤销 / 已过期 / 名额已用完；`2006` ticket 无效或过期；`5003` 并发消费失败。
- 规则：
  - 邀请须 `channel='code'`、`status='pending'`、未过期、`used_count < max_uses`（CAS 消费，写 `registration_invite_use`）；
  - 有 `ticket` 时写 `miniapp` 凭证；`register_source='invite'`；授 `ROLE_NORMAL`；**绝不授 `ROLE_ADMIN`**。

### 2.7 `GET /api/me`

- 鉴权：登录（任意有效用户）。
- 响应：`MeView`（见 [README §6](README.md#6-公共视图对象被各域文档引用)）。
- 规则：`status` 为 `pending` 的用户不会持有 token（首登即激活）。

### 2.8 `PATCH /api/me`

- 鉴权：登录。
- 请求（至少一项）：`{ "nickname": "小明", "username": "xiaoming" }`
- 响应：`MeView`
- 错误：`1017` 用户名格式错 / 保留字 / 已被占用 / `username_change_count ≥ 1`；`5011` 用户名已被占用（并发/占用，同 `1017` 文案区分）；`1004` 昵称超 20 字。
- 规则：`username` 自助只能改 1 次（成功后 `username_change_count+1`）；`nickname` 不唯一；用户名保留字（`admin/support/official/root/system`）拒绝。

### 2.9 `PUT /api/me/password`

- 鉴权：登录。
- 请求：`{ "oldPassword": "...", "newPassword": "..." }`
- 响应：`200 { "code": 0, "message": "ok", "data": null }`
- 错误：`1017` 新密码不满足强度（8–64、含字母与数字）或与旧密码相同；`2004` 已设过密码时 `oldPassword` 错误 / 缺失。
- 规则：首次设密码（`hasPassword=false`）可省略 `oldPassword`；写 `sys_user_identity(provider='password', identifier=user_id)` upsert（`verified=1, allow_login=1`）；**不递增 `token_version`**（其他设备会话继续有效，对齐 daily）。

### 2.10 `PUT /api/me/prefs`

- 鉴权：登录。
- 请求：`{ "openReversalChainOnTap": true }`
- 响应：`{ "openReversalChainOnTap": true }`
- 规则：`user_pref` upsert；只影响前端"点击流水是否自动展开冲红链"。

---

## 3. 退出

无服务端接口：前端删除本地 token 即退出；禁用 / 换绑后旧 token 在下一请求由 L1 拦截（`401/2003`）。
