package app.aibrowser.proxy.config

import com.google.gson.*
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader

/** Apply limits before allocating a tree or passing an ambiguous object to Go's case-insensitive decoder. */
internal object ConfigJson {
    val gson: Gson = GsonBuilder().disableHtmlEscaping().create()

    fun read(text: String): JsonElement {
        var remaining = 350_000
        val reader = JsonReader(StringReader(text)).apply { strictness = Strictness.STRICT }
        fun readValue(depth: Int): JsonElement {
            if (depth > 64 || --remaining < 0) throw ConfigLimit()
            return when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> JsonObject().apply {
                    val names = HashSet<String>()
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val name = reader.nextName()
                        require(names.add(name.lowercase()))
                        add(name, readValue(depth + 1))
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> JsonArray().apply {
                    reader.beginArray()
                    while (reader.hasNext()) add(readValue(depth + 1))
                    reader.endArray()
                }
                JsonToken.STRING -> JsonPrimitive(reader.nextString())
                JsonToken.NUMBER -> JsonParser.parseString(reader.nextString())
                JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
                JsonToken.NULL -> { reader.nextNull(); JsonNull.INSTANCE }
                else -> error("INVALID_INPUT")
            }
        }
        return reader.use { readValue(0).also { require(reader.peek() == JsonToken.END_DOCUMENT) } }
    }

    fun canonical(value: JsonElement): JsonElement = when {
        value.isJsonObject -> JsonObject().apply {
            value.asJsonObject.entrySet().sortedBy { it.key }.forEach { (k, v) -> add(k, canonical(v)) }
        }
        value.isJsonArray -> JsonArray().apply { value.asJsonArray.forEach { add(canonical(it)) } }
        else -> value
    }
}

internal class ConfigLimit : RuntimeException()
