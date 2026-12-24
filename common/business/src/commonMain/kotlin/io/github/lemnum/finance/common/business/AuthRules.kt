package io.github.lemnum.finance.common.business

/**
 * 账号 / 注册邀请的业务校验规则（服务端与各端共用同一份口径）。
 *
 * 与服务端原有实现逐字节等价：手机号 `1[3-9]` 开头 11 位；用户名小写字母开头、
 * 允许小写字母/数字/下划线、长度 4–20；邀请码 8 位且排除 `0O1IL`；密码 8–64 位且同时含字母与数字。
 */
object AuthRules {

    const val PHONE_REGEX: String = "^1[3-9]\\d{9}$"
    const val USERNAME_REGEX: String = "^[a-z][a-z0-9_]{3,19}$"
    const val INVITE_CODE_REGEX: String = "^[23456789ABCDEFGHJKMNPQRSTUVWXYZ]{8}$"

    /** 邀请码字符集（无 `0O1IL` 易混淆字符）。 */
    const val INVITE_CODE_CHARSET: String = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    const val INVITE_CODE_LENGTH: Int = 8

    const val NICKNAME_MAX: Int = 20
    const val PASSWORD_MIN: Int = 8
    const val PASSWORD_MAX: Int = 64

    private val PHONE = Regex(PHONE_REGEX)
    private val USERNAME = Regex(USERNAME_REGEX)
    private val INVITE = Regex(INVITE_CODE_REGEX)

    @JvmStatic
    fun isValidPhone(phone: String?): Boolean = phone != null && PHONE.matches(phone)

    @JvmStatic
    fun isValidUsername(username: String?): Boolean = username != null && USERNAME.matches(username)

    /** 邀请码校验：大小写不敏感、忽略首尾空白。 */
    @JvmStatic
    fun isValidInviteCode(code: String?): Boolean = code != null && INVITE.matches(code.trim().uppercase())

    /** 规范化邀请码（去空白 + 转大写）；调用前应先用 [isValidInviteCode] 校验。 */
    @JvmStatic
    fun normalizeInviteCode(code: String): String = code.trim().uppercase()

    @JvmStatic
    fun isValidPassword(password: String?): Boolean {
        if (password == null || password.length < PASSWORD_MIN || password.length > PASSWORD_MAX) return false
        var hasLetter = false
        var hasDigit = false
        for (c in password) {
            if (c in 'A'..'Z' || c in 'a'..'z') hasLetter = true
            if (c in '0'..'9') hasDigit = true
        }
        return hasLetter && hasDigit
    }

    @JvmStatic
    fun isValidNickname(nickname: String?): Boolean = nickname == null || nickname.length <= NICKNAME_MAX
}
