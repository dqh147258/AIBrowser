package app.aibrowser.proxy.config.upstream.util

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.IDN
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64

object JsonUtil {
    private val gson = Gson()
    fun <T> fromJson(src: String, cls: Class<T>): T? = gson.fromJson(src, cls)
    fun toJson(src: Any?): String = gson.toJson(src)
    fun parseString(src: String?): JsonObject? =
        src?.takeIf(String::isNotBlank)?.let { JsonParser.parseString(it).asJsonObject }
}

object Utils {
    fun decode(input: String): String {
        val compact = input.filterNot(Char::isWhitespace).replace('-', '+').replace('_', '/')
        return Base64.getDecoder().decode(compact).toString(Charsets.UTF_8)
    }

    fun encode(input: String, urlSafe: Boolean = false): String =
        (if (urlSafe) Base64.getUrlEncoder() else Base64.getEncoder()).encodeToString(input.toByteArray())
    fun decodeURIComponent(value: String): String = URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    fun encodeURIComponent(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    fun fixIllegalUrl(value: String): String = value.replace(" ", "%20").replace("|", "%7C")
    fun getIpv6Address(address: String?): String =
        if (!address.isNullOrBlank() && ':' in address && !address.startsWith('[')) "[$address]" else address.orEmpty()
    fun parseInt(value: String?): Int = value?.toIntOrNull() ?: 0
    fun isDomainName(value: String?): Boolean =
        !value.isNullOrBlank() && ':' !in value && !value.all { it == '.' || it.isDigit() } &&
            runCatching { IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES) }.isSuccess
}

object HttpUtil {
    fun toIdnDomain(value: String): String =
        if (value.all { it.code < 128 }) value else IDN.toASCII(value, IDN.ALLOW_UNASSIGNED)
}
