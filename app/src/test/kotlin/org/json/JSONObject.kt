package org.json

// JVM android.jar only supplies throwing stubs. Exercise the settings field mapping
// with the same primitive overloads, without shipping a JSON library or parser.
class JSONObject {
    private val fields = mutableMapOf<String, Any>()
    fun put(key: String, value: Boolean) = apply { fields[key] = value }
    fun put(key: String, value: Int) = apply { fields[key] = value }
    fun put(key: String, value: Long) = apply { fields[key] = value }
    fun has(key: String) = key in fields
    fun optBoolean(key: String, fallback: Boolean) = fields[key] as? Boolean ?: fallback
    fun optInt(key: String, fallback: Int) = (fields[key] as? Number)?.toInt() ?: fallback
    fun optLong(key: String, fallback: Long) = (fields[key] as? Number)?.toLong() ?: fallback
}
