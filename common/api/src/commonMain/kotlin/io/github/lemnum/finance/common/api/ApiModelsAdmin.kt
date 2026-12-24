package io.github.lemnum.finance.common.api

/** 平台管理端（`/api/admin`）契约视图。 */

data class AdminOverviewView(
    val userCount: Long,
    val activeUserCount: Long,
    val disabledUserCount: Long,
    val todayNewUsers: Long,
    val ledgerCount: Long,
    val ledgerMemberCount: Long,
    val todaySmsCount: Long,
    val usableInviteCount: Long,
)

data class AdminUserRow(
    val id: String,
    val username: String?,
    val nickname: String?,
    val status: String,
    val registerSource: String?,
    val roles: List<String>,
    val isAdmin: Boolean,
    val registeredAt: Long?,
    val activatedAt: Long?,
    val lastLoginAt: Long?,
)

data class AdminIdentityView(
    val provider: String,
    val verified: Boolean,
    val allowLogin: Boolean,
    val lastLoginAt: Long?,
)

data class AdminCapabilityView(val capCode: String, val capValue: Long)

data class AdminUserDetail(
    val id: String,
    val username: String?,
    val nickname: String?,
    val status: String,
    val registerSource: String?,
    val roles: List<String>,
    val isAdmin: Boolean,
    val registeredAt: Long?,
    val activatedAt: Long?,
    val lastLoginAt: Long?,
    val identities: List<AdminIdentityView>,
    val capabilities: List<AdminCapabilityView>,
    val isSelf: Boolean,
    val isLastActiveAdmin: Boolean,
)

data class AdminConfigItem(
    val key: String,
    val value: String?,
    val valueType: String?,
    val remark: String?,
    val updatedByUserId: String?,
    val updatedAt: Long?,
    val editableBy: List<String>?,
)

data class RegistrationInviteView(
    val id: String,
    val code: String,
    val channel: String,
    val targetValue: String?,
    val maxUses: Int,
    val usedCount: Int,
    val remainingUses: Int,
    val status: String,
    val expired: Boolean,
    val usable: Boolean,
    val expireAt: Long?,
    val createdByUserId: String?,
    val createdAt: Long?,
)

data class AdminLogView(
    val id: String,
    val operatorUserId: String?,
    val targetType: String?,
    val targetId: String?,
    val action: String,
    val before: Any?,
    val after: Any?,
    val requestId: String?,
    val createdAt: Long?,
)

data class RoleTemplatePermissionView(val permCode: String, val allow: Boolean)

data class RoleTemplateView(
    val roleCode: String,
    val roleName: String,
    val isBuiltin: Boolean,
    val sortOrder: Int,
    val permissions: List<RoleTemplatePermissionView>,
)

data class RoleTemplatesView(val roles: List<RoleTemplateView>)
