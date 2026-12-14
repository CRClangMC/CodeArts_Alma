package com.alma.util

/**
 * 账号角色判定（design §4.1.4 / §4.2.4）：纯函数、大小写敏感、无 Android 依赖。
 */
object FamilyRoleResolver {
    enum class Role {
        FAMILY,
        NON_FAMILY,
        UNDETERMINED
    }

    fun resolve(role: String?): Role = when {
        role == "family" -> Role.FAMILY
        role.isNullOrEmpty() -> Role.UNDETERMINED
        else -> Role.NON_FAMILY
    }
}