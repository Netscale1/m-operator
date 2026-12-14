package com.moperator.json

/**
 * The subset of org.json the stores use, in common code: same names and the same text format, so
 * projects and clips saved by earlier Android builds load unchanged on every platform.
 */
internal class JSONException(message: String) : RuntimeException(message)

internal class JSONObject() {
    private val map = LinkedHashMap<String, Any?>()

    constructor(text: String) : this() {
        val v = Parser(text).value()
        if (v !is JSONObject) throw JSONException("Not a JSON object")
        map.putAll(v.map)
    }

    fun put(name: String, value: Any?): JSONObject {
        if (value == null) map.remove(name) else map[name] = wrap(value)
        return this
    }
    fun has(name: String) = map.containsKey(name)
    fun isNull(name: String) = map[name].let { it == null || it == NULL }
    fun length() = map.size
    fun keys(): Iterator<String> = map.keys.iterator()
    fun remove(name: String): Any? = map.remove(name)
    fun opt(name: String): Any? = map[name]
    fun get(name: String): Any = map[name] ?: throw JSONException("JSONObject[\"$name\"] not found.")

    fun getInt(name: String) = num(get(name), name).toInt()
    fun getLong(name: String) = num(get(name), name).toLong()
    fun getDouble(name: String) = num(get(name), name).toDouble()
    fun getString(name: String): String = get(name).let { if (it is String) it else it.toString() }
    fun getBoolean(name: String): Boolean = bool(get(name)) ?: throw JSONException("JSONObject[\"$name\"] is not a boolean.")
    fun getJSONArray(name: String) = get(name) as? JSONArray ?: throw JSONException("JSONObject[\"$name\"] is not a JSONArray.")
    fun getJSONObject(name: String) = get(name) as? JSONObject ?: throw JSONException("JSONObject[\"$name\"] is not a JSONObject.")

    fun optInt(name: String, fallback: Int = 0) = numOrNull(opt(name))?.toInt() ?: fallback
    fun optLong(name: String, fallback: Long = 0) = numOrNull(opt(name))?.toLong() ?: fallback
    fun optDouble(name: String, fallback: Double = Double.NaN) = numOrNull(opt(name))?.toDouble() ?: fallback
    fun optString(name: String, fallback: String = ""): String = opt(name).let { if (it == null || it == NULL) fallback else if (it is String) it else it.toString() }
    fun optBoolean(name: String, fallback: Boolean = false) = bool(opt(name)) ?: fallback
    fun optJSONArray(name: String) = opt(name) as? JSONArray
    fun optJSONObject(name: String) = opt(name) as? JSONObject

    override fun toString() = StringBuilder().also { write(it) }.toString()
    internal fun write(sb: StringBuilder) {
        sb.append('{')
        var first = true
        for ((k, v) in map) {
            if (!first) sb.append(','); first = false
            quote(k, sb); sb.append(':'); writeValue(v, sb)
        }
        sb.append('}')
    }

    companion object {
        val NULL: Any = object { override fun toString() = "null" }
    }
}

internal class JSONArray() {
    private val list = ArrayList<Any?>()

    constructor(text: String) : this() {
        val v = Parser(text).value()
        if (v !is JSONArray) throw JSONException("Not a JSON array")
        list.addAll(v.list)
    }
    constructor(values: Collection<*>) : this() { values.forEach { list.add(wrap(it)) } }

    fun put(value: Any?): JSONArray { list.add(wrap(value)); return this }
    fun length() = list.size
    fun opt(i: Int): Any? = list.getOrNull(i)
    fun get(i: Int): Any = list.getOrNull(i) ?: throw JSONException("Index $i out of range")
    fun isNull(i: Int) = opt(i).let { it == null || it == JSONObject.NULL }
    fun getInt(i: Int) = num(get(i), "$i").toInt()
    fun getLong(i: Int) = num(get(i), "$i").toLong()
    fun getDouble(i: Int) = num(get(i), "$i").toDouble()
    fun getString(i: Int): String = get(i).let { if (it is String) it else it.toString() }
    fun getBoolean(i: Int): Boolean = bool(get(i)) ?: throw JSONException("JSONArray[$i] is not a boolean.")
    fun getJSONArray(i: Int) = get(i) as? JSONArray ?: throw JSONException("JSONArray[$i] is not a JSONArray.")
    fun getJSONObject(i: Int) = get(i) as? JSONObject ?: throw JSONException("JSONArray[$i] is not a JSONObject.")
    fun optInt(i: Int, fallback: Int = 0) = numOrNull(opt(i))?.toInt() ?: fallback
    fun optDouble(i: Int, fallback: Double = Double.NaN) = numOrNull(opt(i))?.toDouble() ?: fallback
    fun optString(i: Int, fallback: String = ""): String = opt(i).let { if (it == null || it == JSONObject.NULL) fallback else it.toString() }
    fun optBoolean(i: Int, fallback: Boolean = false) = bool(opt(i)) ?: fallback
    fun optJSONObject(i: Int) = opt(i) as? JSONObject
    fun optJSONArray(i: Int) = opt(i) as? JSONArray

    override fun toString() = StringBuilder().also { write(it) }.toString()
    internal fun write(sb: StringBuilder) {
        sb.append('[')
        list.forEachIndexed { i, v -> if (i > 0) sb.append(','); writeValue(v, sb) }
        sb.append(']')
    }
}

private fun wrap(v: Any?): Any? = when (v) {
    null, JSONObject.NULL -> JSONObject.NULL
    is JSONObject, is JSONArray, is String, is Boolean, is Int, is Long, is Double -> v
    is Float -> v.toDouble()
    is Short -> v.toInt()
    is Byte -> v.toInt()
    is Collection<*> -> JSONArray(v)
    is IntArray -> JSONArray(v.toList())
    is FloatArray -> JSONArray(v.toList())
    is BooleanArray -> JSONArray(v.toList())
    is Array<*> -> JSONArray(v.toList())
    else -> v.toString()
}

private fun numOrNull(v: Any?): Number? = when (v) {
    is Number -> v
    is String -> v.toDoubleOrNull()
    else -> null
}

private fun num(v: Any, name: String): Number = numOrNull(v) ?: throw JSONException("JSONObject[\"$name\"] is not a number.")

private fun bool(v: Any?): Boolean? = when (v) {
    is Boolean -> v
    "true" -> true
    "false" -> false
    else -> null
}

/** Numbers as org.json writes them: whole doubles without ".0", others as Java's Double.toString. */
private fun number(d: Double): String {
    if (d.isNaN() || d.isInfinite()) throw JSONException("Forbidden numeric value: $d")
    if (d == kotlin.math.floor(d) && kotlin.math.abs(d) < 1e15) return d.toLong().toString()
    return d.toString()
}

private fun writeValue(v: Any?, sb: StringBuilder) {
    when (v) {
        null, JSONObject.NULL -> sb.append("null")
        is JSONObject -> v.write(sb)
        is JSONArray -> v.write(sb)
        is String -> quote(v, sb)
        is Double -> sb.append(number(v))
        is Number, is Boolean -> sb.append(v.toString())
        else -> quote(v.toString(), sb)
    }
}

private fun quote(s: String, sb: StringBuilder) {
    sb.append('"')
    for (c in s) when (c) {
        '"' -> sb.append("\\\"")
        '\\' -> sb.append("\\\\")
        '/' -> sb.append("\\/")
        '\b' -> sb.append("\\b")
        '\n' -> sb.append("\\n")
        '\r' -> sb.append("\\r")
        '\t' -> sb.append("\\t")
        '\u000C' -> sb.append("\\f")
        else -> if (c < ' ') sb.append("\\u").append(c.code.toString(16).padStart(4, '0')) else sb.append(c)
    }
    sb.append('"')
}

private class Parser(val s: String) {
    var i = 0

    fun value(): Any? {
        ws()
        if (i >= s.length) throw JSONException("End of input")
        return when (val c = s[i]) {
            '{' -> obj()
            '[' -> arr()
            '"' -> str()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", JSONObject.NULL)
            else -> if (c == '-' || c in '0'..'9') num() else throw JSONException("Unexpected '$c' at $i")
        }
    }

    fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }

    fun expect(c: Char) { ws(); if (i >= s.length || s[i] != c) throw JSONException("Expected '$c' at $i"); i++ }

    fun obj(): JSONObject {
        val o = JSONObject()
        expect('{'); ws()
        if (s[i] == '}') { i++; return o }
        while (true) {
            ws(); val k = str(); expect(':')
            o.put(k, value())
            ws()
            if (s[i] == ',') { i++; continue }
            expect('}'); return o
        }
    }

    fun arr(): JSONArray {
        val a = JSONArray()
        expect('['); ws()
        if (s[i] == ']') { i++; return a }
        while (true) {
            a.put(value())
            ws()
            if (s[i] == ',') { i++; continue }
            expect(']'); return a
        }
    }

    fun str(): String {
        expect('"')
        val sb = StringBuilder()
        while (true) {
            val c = s[i++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> when (val e = s[i++]) {
                    'b' -> sb.append('\b'); 'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                    'f' -> sb.append('\u000C')
                    'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                    else -> sb.append(e)
                }
                else -> sb.append(c)
            }
        }
    }

    fun word(w: String, v: Any): Any {
        if (!s.startsWith(w, i)) throw JSONException("Unexpected token at $i")
        i += w.length; return v
    }

    fun num(): Number {
        val start = i
        while (i < s.length && (s[i] in "+-.eE" || s[i] in '0'..'9')) i++
        val t = s.substring(start, i)
        if (t.none { it == '.' || it == 'e' || it == 'E' }) t.toLongOrNull()?.let { return if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else it }
        return t.toDouble()
    }
}
