package app.aibrowser.ui.entry

import java.net.URI
import java.net.URISyntaxException

internal const val MAX_ENTRY_NAME_CODE_POINTS: Int = 80

internal sealed interface NameValidationResult {
    data class Valid(
        val trimmed: String,
        val codePoints: Int,
    ) : NameValidationResult

    data class Invalid(
        val message: String,
        val codePoints: Int,
    ) : NameValidationResult
}

internal sealed interface UrlValidationResult {
    data class Valid(
        val trimmed: String,
        val scheme: String,
        val host: String,
    ) : UrlValidationResult

    data class Invalid(
        val message: String,
        val suggestedHttpsUrl: String? = null,
    ) : UrlValidationResult
}

internal fun codePointLength(value: String): Int =
    if (value.isEmpty()) 0 else value.codePointCount(0, value.length)

internal fun containsControlCharacter(value: String): Boolean {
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

internal fun validateName(raw: String, fieldLabel: String): NameValidationResult {
    val trimmed = raw.trim()
    val count = codePointLength(trimmed)
    return when {
        trimmed.isEmpty() -> NameValidationResult.Invalid(
            message = "请输入$fieldLabel",
            codePoints = 0,
        )

        containsControlCharacter(trimmed) -> NameValidationResult.Invalid(
            message = "${fieldLabel}不能包含换行或控制字符",
            codePoints = count,
        )

        count > MAX_ENTRY_NAME_CODE_POINTS -> NameValidationResult.Invalid(
            message = "${fieldLabel}不能超过 $MAX_ENTRY_NAME_CODE_POINTS 个字符（当前 $count）",
            codePoints = count,
        )

        else -> NameValidationResult.Valid(
            trimmed = trimmed,
            codePoints = count,
        )
    }
}

internal fun validateEntryUrl(raw: String): UrlValidationResult {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) {
        return UrlValidationResult.Invalid(message = "请输入网站地址，例如 https://gemini.google.com/")
    }
    if (containsControlCharacter(trimmed)) {
        return UrlValidationResult.Invalid(message = "网址不能包含换行或控制字符")
    }
    if (trimmed.any { it.isWhitespace() }) {
        return UrlValidationResult.Invalid(message = "网址中间不能包含空格")
    }

    val uri = try {
        URI(trimmed)
    } catch (_: URISyntaxException) {
        return UrlValidationResult.Invalid(message = "网址格式无效，请检查拼写和符号")
    }

    val scheme = uri.scheme?.lowercase()
    if (scheme.isNullOrBlank()) {
        val suggestion = buildHttpsSuggestion(trimmed)
        return UrlValidationResult.Invalid(
            message = "网址必须以 https:// 或 http:// 开头",
            suggestedHttpsUrl = suggestion,
        )
    }

    if (scheme != "http" && scheme != "https") {
        return UrlValidationResult.Invalid(
            message = "仅支持 http:// 或 https:// 网址，不支持 $scheme 协议",
        )
    }

    if (!uri.isAbsolute || uri.isOpaque) {
        return UrlValidationResult.Invalid(message = "请输入完整的 http:// 或 https:// 网址")
    }

    if (uri.rawUserInfo != null || uri.rawAuthority?.contains('@') == true) {
        return UrlValidationResult.Invalid(message = "网址中不允许包含用户名或密码（@）")
    }

    val host = uri.host
    if (host.isNullOrBlank()) {
        return UrlValidationResult.Invalid(message = "网址必须包含有效的主机名（域名或 IP）")
    }

    if (uri.port != -1 && uri.port !in 1..65535) {
        return UrlValidationResult.Invalid(message = "网址端口号必须在 1–65535 之间")
    }

    return UrlValidationResult.Valid(
        trimmed = trimmed,
        scheme = scheme,
        host = host,
    )
}

private fun buildHttpsSuggestion(trimmed: String): String? {
    if (trimmed.contains(':') || trimmed.contains('@') || trimmed.startsWith('/')) {
        return null
    }
    val candidate = if (trimmed.contains('/')) {
        "https://$trimmed"
    } else {
        "https://$trimmed/"
    }
    val parsed = try {
        URI(candidate)
    } catch (_: URISyntaxException) {
        return null
    }
    val host = parsed.host ?: return null
    if (!host.contains('.')) return null
    return candidate
}

internal fun profileInitial(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return "?"
    val firstCodePoint = trimmed.codePointAt(0)
    return String(Character.toChars(firstCodePoint)).uppercase()
}
