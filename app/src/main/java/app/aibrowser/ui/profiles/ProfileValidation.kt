package app.aibrowser.ui.profiles

import java.net.URI
import java.net.URISyntaxException

internal const val MAX_PROFILE_NAME_CODE_POINTS: Int = 80

internal sealed interface ProfileNameValidation {
    data class Valid(
        val trimmed: String,
        val codePoints: Int,
    ) : ProfileNameValidation

    data class Invalid(
        val message: String,
        val codePoints: Int,
    ) : ProfileNameValidation
}

internal fun profileCodePointLength(value: String): Int =
    if (value.isEmpty()) 0 else value.codePointCount(0, value.length)

internal fun containsIsoControl(value: String): Boolean {
    var index = 0
    while (index < value.length) {
        val codePoint = value.codePointAt(index)
        if (Character.isISOControl(codePoint)) {
            return true
        }
        index += Character.charCount(codePoint)
    }
    return false
}

internal fun validateProfileName(raw: String): ProfileNameValidation {
    val trimmed = raw.trim()
    val count = profileCodePointLength(trimmed)
    return when {
        trimmed.isEmpty() -> ProfileNameValidation.Invalid(
            message = "请输入账号 Profile 名称",
            codePoints = 0,
        )

        containsIsoControl(trimmed) -> ProfileNameValidation.Invalid(
            message = "名称不能包含换行或控制字符",
            codePoints = count,
        )

        count > MAX_PROFILE_NAME_CODE_POINTS -> ProfileNameValidation.Invalid(
            message = "名称不能超过 $MAX_PROFILE_NAME_CODE_POINTS 个字符（当前 $count）",
            codePoints = count,
        )

        else -> ProfileNameValidation.Valid(
            trimmed = trimmed,
            codePoints = count,
        )
    }
}

/**
 * Extracts only the host component of an entry URL for safe display in
 * profile reference lists and confirmation dialogs (never showing query strings).
 */
internal fun extractDisplayHost(url: String): String {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return "未知站点"
    return try {
        val uri = URI(trimmed)
        uri.host?.takeIf { it.isNotBlank() } ?: "未知站点"
    } catch (_: URISyntaxException) {
        "未知站点"
    }
}

internal fun profileMonogram(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return "?"
    val firstCodePoint = trimmed.codePointAt(0)
    return String(Character.toChars(firstCodePoint)).uppercase()
}
