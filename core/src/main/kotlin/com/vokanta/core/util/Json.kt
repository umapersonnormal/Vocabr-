package com.vokanta.core.util

/** Small dependency-free JSON reader/writer (maps, lists, strings, numbers, booleans, null). */
object Json {
    fun parse(text: String): Any? = Parser(text).run { val v = value(); ws(); if (i != s.length) err("trailing data"); v }

    fun write(v: Any?, indent: Boolean = true): String = StringBuilder().also { w(it, v, if (indent) 0 else -1) }.toString()

    private fun w(sb: StringBuilder, v: Any?, lvl: Int) {
        when (v) {
            null -> sb.append("null")
            is String -> str(sb, v)
            is Boolean -> sb.append(v)
            is Int, is Long, is Short, is Byte -> sb.append(v.toString())
            is Number -> {
                val d = v.toDouble()
                if (d.isNaN() || d.isInfinite()) sb.append("0")
                else if (d == Math.rint(d) && Math.abs(d) < 1e15) sb.append(d.toLong()) else sb.append(d)
            }
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) sb.append(','); first = false
                    nl(sb, lvl + 1); str(sb, k.toString()); sb.append(if (lvl >= 0) ": " else ":"); w(sb, x, if (lvl >= 0) lvl + 1 else -1)
                }
                if (!first) nl(sb, lvl)
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (x in v) {
                    if (!first) sb.append(','); first = false
                    nl(sb, lvl + 1); w(sb, x, if (lvl >= 0) lvl + 1 else -1)
                }
                if (!first) nl(sb, lvl)
                sb.append(']')
            }
            is IntArray -> w(sb, v.toList(), lvl)
            is DoubleArray -> w(sb, v.toList(), lvl)
            else -> str(sb, v.toString())
        }
    }

    private fun nl(sb: StringBuilder, lvl: Int) { if (lvl >= 0) { sb.append('\n'); repeat(lvl) { sb.append("  ") } } }

    private fun str(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) when (c) {
            '"' -> sb.append("\\\""); '\\' -> sb.append("\\\\"); '\n' -> sb.append("\\n"); '\r' -> sb.append("\\r"); '\t' -> sb.append("\\t")
            else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
        }
        sb.append('"')
    }

    private class Parser(val s: String) {
        var i = 0
        fun err(m: String): Nothing = throw IllegalArgumentException("JSON inválido em $i: $m")
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws(); if (i >= s.length) err("fim inesperado")
            return when (s[i]) {
                '{' -> obj(); '[' -> arr(); '"' -> string()
                't' -> lit("true", true); 'f' -> lit("false", false); 'n' -> lit("null", null)
                else -> num()
            }
        }
        fun lit(t: String, v: Any?): Any? { if (!s.startsWith(t, i)) err("literal"); i += t.length; return v }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>(); i++; ws()
            if (s[i] == '}') { i++; return m }
            while (true) {
                ws(); val k = string(); ws(); if (s[i] != ':') err(":"); i++
                m[k] = value(); ws()
                when (s[i]) { ',' -> i++; '}' -> { i++; return m }; else -> err(", ou }") }
            }
        }
        fun arr(): List<Any?> {
            val l = ArrayList<Any?>(); i++; ws()
            if (s[i] == ']') { i++; return l }
            while (true) {
                l.add(value()); ws()
                when (s[i]) { ',' -> i++; ']' -> { i++; return l }; else -> err(", ou ]") }
            }
        }
        fun string(): String {
            if (s[i] != '"') err("string"); i++
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) err("string não terminada")
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        val e = s[i++]
                        when (e) {
                            'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                            'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }
        fun num(): Number {
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            val t = s.substring(st, i)
            if (t.isEmpty()) err("valor")
            return if (t.any { it in ".eE" }) t.toDouble() else t.toLongOrNull() ?: t.toDouble()
        }
    }
}

fun Map<*, *>.d(k: String, def: Double): Double = (this[k] as? Number)?.toDouble() ?: def
fun Map<*, *>.i(k: String, def: Int): Int = (this[k] as? Number)?.toInt() ?: def
fun Map<*, *>.l(k: String, def: Long): Long = (this[k] as? Number)?.toLong() ?: def
fun Map<*, *>.s(k: String): String? = this[k] as? String
fun Map<*, *>.b(k: String, def: Boolean): Boolean = (this[k] as? Boolean) ?: def
