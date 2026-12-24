package io.github.lemnum.finance.common.api

/**
 * 跨端 HTTP/JSON 契约对象（字段名与 docs/api/ 的 camelCase 一致）。
 * 金额一律为「分」的整数；时间戳为 UTC 毫秒；业务日期为 `yyyy-MM-dd` 文本。
 */

/** 统一响应壳：`{ code, message, data }`。 */
data class ApiEnvelope<T>(val code: Int, val message: String, val data: T?) {
    companion object {
        @JvmStatic
        fun <T> ok(data: T?): ApiEnvelope<T> = ApiEnvelope(ErrorCodes.OK, "ok", data)
    }
}

/** 分页响应：`{ items, total, page, size, hasMore }`。 */
data class PageResult<T>(val items: List<T>, val total: Int, val page: Int, val size: Int, val hasMore: Boolean) {
    companion object {
        @JvmStatic
        fun <T> of(items: List<T>, total: Int, page: Int, size: Int): PageResult<T> =
            PageResult(items, total, page, size, page * size < total)
    }
}

// ---------------- 账号与鉴权 ----------------

data class PrefsView(val openReversalChainOnTap: Boolean)

data class IdentityView(val provider: String, val verified: Boolean, val allowLogin: Boolean)

data class MeView(
    val id: String,
    val username: String?,
    val nickname: String?,
    val status: String,
    val registerSource: String?,
    val roles: List<String>,
    val isAdmin: Boolean,
    val systemPermissions: List<String>,
    val hasPassword: Boolean,
    val identities: List<IdentityView>,
    val prefs: PrefsView,
    val createdAt: Long?,
    val activatedAt: Long?,
)

// ---------------- 账本与成员 ----------------

data class LedgerView(
    val id: String,
    val name: String,
    val currency: String,
    val status: String,
    val archivedAt: Long?,
    val createdAt: Long?,
    val updatedAt: Long?,
    val ownerMemberId: String?,
    val createdByUserId: String?,
    val memberCount: Int,
    val myRoleCode: String?,
    val isOwner: Boolean,
    val permissions: List<String>,
)

data class MemberView(
    val id: String,
    val userId: String,
    val username: String?,
    val nickname: String?,
    val roleCode: String,
    val roleName: String?,
    val isOwner: Boolean,
    val status: String,
    val remark: String?,
    val canRemove: Boolean,
    val canRemark: Boolean,
    val joinedAt: Long?,
)

data class RoleView(
    val roleCode: String,
    val roleName: String,
    val permissions: List<String>,
)

data class LedgerInviteView(
    val id: String,
    val inviteeType: String,
    val inviteeValue: String?,
    val presetRoleCode: String,
    val status: String,
    val remark: String?,
    val expireAt: Long?,
    val createdAt: Long?,
)

data class MyLedgerInviteView(
    val id: String,
    val ledgerId: String,
    val ledgerName: String?,
    val inviterName: String?,
    val presetRoleCode: String,
    val status: String,
    val expireAt: Long?,
    val createdAt: Long?,
)

// ---------------- 公共引用 ----------------

data class AccountRefView(val id: String, val name: String?, val tailNo: String?)
