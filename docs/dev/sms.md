# 短信通道配置（对齐 daily）

验证码的生成、哈希落库、错 5 次作废与一次性消费都在本项目 `AuthService` 里完成；短信通道只负责
把验证码送到手机。通道在启动时按 `sms.provider`（环境变量 `SMS_PROVIDER`）二选一：

| `SMS_PROVIDER` | 实现 | 说明 |
|---|---|---|
| `log`（默认） | `LogSmsSender` | 不发真短信，验证码只打进服务端日志 `[SMS-LOG] phone=138****8000 code=...`，本地/测试用 |
| `aliyun` | `AliyunSmsSender` | 阿里云号码认证服务·短信认证（`Dypnsapi` 的 `SendSmsVerifyCode`），与 daily 同一方案、同一套环境变量 |

## 部署环境准备（与 daily 同名变量）

真实密钥只在部署环境的 `app.env`（以及云控制台），**不入任何仓库**。
本项目环境变量名与 daily 完全一致，上线时把那几行原样带到本服务启动环境即可（`SMS_PROVIDER=aliyun`）：

```ini
SMS_PROVIDER=aliyun
ALIYUN_SMS_ACCESS_KEY_ID=<RAM 子用户 AK>          # 授予 AliyunDypnsFullAccess，别用主账号
ALIYUN_SMS_ACCESS_KEY_SECRET=<RAM 子用户 SK>
ALIYUN_SMS_SIGN_NAME_B64=<签名名的 UTF-8 base64>  # 中文签名必须用 base64，优先于 ALIYUN_SMS_SIGN_NAME
ALIYUN_SMS_TEMPLATE_CODE=<模板 Code，如 100001>
# 可选：
ALIYUN_SMS_ENDPOINT=dypnsapi.aliyuncs.com
ALIYUN_SMS_TIMEOUT_MS=3000
```

- 签名与模板来自阿里云控制台「号码认证服务 → 短信认证参数配置」的系统赠送项，两者必须配套
  （系统赠送签名只能用系统赠送模板），且模板变量是 `${code}`、`${min}`。
- 签名名有中文时用 `ALIYUN_SMS_SIGN_NAME_B64`（`echo -n '签名名' | base64`），纯 ASCII 可用
  `ALIYUN_SMS_SIGN_NAME`。
- `SMS_PROVIDER=aliyun` 但上面四项缺任何一个：应用**启动即失败**（不留到第一次发验证码才暴露）。

## 行为约定

- 发送在业务事务之外调用；成功写 `sms_send_log(result='ok', provider='aliyun', provider_msg_id=RequestId)`。
- 服务商返回非 `OK` 或网络异常：写 `result='fail'` 记录 `error_code`，**验证码立即作废**，接口返回
  `502/9003`（`短信服务异常，请稍后重试`）；日志里带错误码提示（如未授 Dypns 权限、签名/模板不配套）。
- 频控四道（同号 60s、同号 24h ≤5、同 IP 1h ≤10、全站日上限）参数在 `system_config`，
  **只统计成功发送**（`result='ok'`）；失败不占额度。
- 验证码 5 分钟有效、错 5 次作废；手机号在日志里脱敏。

## 代码位置

- `server/application/.../port/SmsSender.java` — 端口（应用层定义）
- `server/infrastructure/.../integration/sms/SmsSenderConfig.java` — 启动时选通道
- `server/infrastructure/.../integration/sms/LogSmsSender.java` — 本地日志通道
- `server/infrastructure/.../integration/aliyun/AliyunDypnsApi.java` — RPC 签名客户端（HMAC-SHA1）
- `server/infrastructure/.../integration/aliyun/AliyunSmsSender.java` — `SendSmsVerifyCode` 调用与错误码提示
- `server/bootstrap/src/main/resources/application.yml` — `sms.*` 占位符（默认 `log`）
