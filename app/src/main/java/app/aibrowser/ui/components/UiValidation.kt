package app.aibrowser.ui.components

import java.net.IDN
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

internal const val MAX_NAME_CODE_POINTS: Int = 80

internal sealed interface NameValidation {
    val codePoints: Int

    data class Valid(val trimmed: String, override val codePoints: Int) : NameValidation
    data class Invalid(val message: String, override val codePoints: Int) : NameValidation
}

internal sealed interface UrlValidation {
    data class Valid(val trimmed: String, val scheme: String, val host: String) : UrlValidation
    data class Invalid(val message: String, val suggestedHttpsUrl: String? = null) : UrlValidation
}

internal fun codePointCount(value: String): Int =
    if (value.isEmpty()) 0 else value.codePointCount(0, value.length)

internal fun hasControlCharacter(value: String): Boolean {
    var index = 0
    while (index < value.length) {
        val cp = value.codePointAt(index)
        if (Character.isISOControl(cp)) return true
        index += Character.charCount(cp)
    }
    return false
}

internal fun validateDisplayName(raw: String, fieldLabel: String): NameValidation {
    val trimmed = raw.trim()
    val count = codePointCount(trimmed)
    return when {
        trimmed.isEmpty() -> NameValidation.Invalid("请输入$fieldLabel", 0)
        hasControlCharacter(trimmed) -> NameValidation.Invalid("${fieldLabel}不能包含换行或控制字符", count)
        count > MAX_NAME_CODE_POINTS -> NameValidation.Invalid(
            "${fieldLabel}不能超过 $MAX_NAME_CODE_POINTS 个字符（当前 $count）",
            count,
        )
        else -> NameValidation.Valid(trimmed, count)
    }
}

internal fun validateWebUrl(raw: String): UrlValidation {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) {
        return UrlValidation.Invalid("请输入网站地址")
    }
    if (hasControlCharacter(trimmed)) {
        return UrlValidation.Invalid("网址不能包含换行或控制字符")
    }
    if (trimmed.any(Char::isWhitespace)) {
        return UrlValidation.Invalid("网址不能包含空格")
    }
    val uri = try {
        URI(trimmed)
    } catch (_: URISyntaxException) {
        return UrlValidation.Invalid("网址格式无效")
    }
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    if (scheme.isNullOrBlank()) {
        return UrlValidation.Invalid(
            message = "网址需以 https:// 或 http:// 开头",
            suggestedHttpsUrl = suggestHttpsUrl(trimmed),
        )
    }
    if (scheme != "http" && scheme != "https") {
        return UrlValidation.Invalid("仅支持 http:// 或 https:// 网址")
    }
    val authority = uri.rawAuthority.orEmpty()
    if (!uri.isAbsolute || uri.isOpaque || authority.isEmpty()) {
        return UrlValidation.Invalid("请输入完整的 http:// 或 https:// 网址")
    }
    if (uri.rawUserInfo != null || '@' in authority) {
        return UrlValidation.Invalid("网址不能包含用户名或密码（@）")
    }
    val uriHost = uri.host
    val resolvedHost = if (!uriHost.isNullOrBlank()) {
        if (uri.port != -1 && uri.port !in 1..65535) {
            return UrlValidation.Invalid("端口号需在 1–65535 之间")
        }
        uriHost
    } else {
        // 与 StoreValidation 保持一致：允许国际化域名（IDN）。
        val hostPart = authority.substringBeforeLast(':', authority)
        if (hostPart.none { it.code > 0x7f }) {
            return UrlValidation.Invalid("网址缺少有效的主机名")
        }
        val asciiHost = runCatching { IDN.toASCII(hostPart, IDN.USE_STD3_ASCII_RULES) }.getOrNull()
            ?: return UrlValidation.Invalid("网址主机名无效")
        val portSuffix = authority.removePrefix(hostPart)
        val probe = runCatching { URI("https://$asciiHost$portSuffix") }.getOrNull()
            ?: return UrlValidation.Invalid("网址格式无效")
        if (probe.host.isNullOrBlank()) return UrlValidation.Invalid("网址缺少有效的主机名")
        if (probe.port != -1 && probe.port !in 1..65535) {
            return UrlValidation.Invalid("端口号需在 1–65535 之间")
        }
        hostPart
    }
    return UrlValidation.Valid(trimmed = trimmed, scheme = scheme, host = resolvedHost)
}

private fun suggestHttpsUrl(trimmed: String): String? {
    if (trimmed.contains(':') || trimmed.contains('@') || trimmed.startsWith('/')) return null
    val candidate = if (trimmed.contains('/')) "https://$trimmed" else "https://$trimmed/"
    val host = runCatching { URI(candidate).host }.getOrNull() ?: return null
    return candidate.takeIf { '.' in host }
}

/** 仅提取主机名用于安全展示，永不暴露路径或查询参数。 */
internal fun displayHostOf(url: String): String {
    val trimmed = url.trim()
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd <= 0) return "未知站点"
    var authority = trimmed.substring(schemeEnd + 3)
    val end = authority.indexOfFirst { it == '/' || it == '?' || it == '#' || it == '\\' }
    if (end >= 0) authority = authority.substring(0, end)
    authority = authority.substringAfterLast('@')
    val host = if (authority.startsWith("[")) {
        authority.substringBefore(']').removePrefix("[")
    } else {
        authority.substringBefore(':')
    }.trimEnd('.')
    return if (host.isBlank()) "未知站点" else runCatching {
        IDN.toUnicode(host, IDN.ALLOW_UNASSIGNED)
    }.getOrDefault(host)
}

internal fun firstGlyphOf(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return "?"
    val cp = trimmed.codePointAt(0)
    return String(Character.toChars(cp)).uppercase(Locale.ROOT)
}

internal fun stableHash(key: String): Int {
    var hash = 0x811C9DC5.toInt()
    for (ch in key) {
        hash = hash xor ch.code
        hash *= 0x01000193
    }
    return hash and 0x7FFFFFFF
}
