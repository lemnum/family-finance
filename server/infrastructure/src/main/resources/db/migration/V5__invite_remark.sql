-- 邀请时预填的成员备注（仅 owner 可见的私称）：发起邀请时写入，受邀人接受邀请时落到 ledger_member.remark
ALTER TABLE ledger_invite ADD COLUMN remark TEXT;
