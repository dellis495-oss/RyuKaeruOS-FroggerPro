// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

private fun check(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

object JsonTest {
    fun parsesNestedObjects() {
        val v = Json.parse("""{"a":{"b":[1,2.5,{"c":null}],"d":true},"e":false}""") as Map<*, *>
        val a = v["a"] as Map<*, *>
        val b = a["b"] as List<*>
        check(b[0] == 1.0 && b[1] == 2.5, "numbers: $b")
        check((b[2] as Map<*, *>).containsKey("c") && (b[2] as Map<*, *>)["c"] == null, "null: $b")
        check(a["d"] == true && v["e"] == false, "booleans")
    }

    fun parsesEscapes() {
        val v = Json.parse("\"q\\\" b\\\\ n\\n t\\t \\u00e9 é \\/\"")
        check(v == "q\" b\\ n\n t\t é é /", "escapes: $v")
    }

    fun preservesKeyOrder() {
        val v = Json.parse("""{"z":1,"a":2,"m":3}""") as Map<*, *>
        check(v.keys.toList() == listOf("z", "a", "m"), "order: ${v.keys}")
    }

    fun malformedReturnsNullOrThrowsJsonException() {
        for (s in listOf("", "{", """{"a":""", """{"a":1""", "[1,", "nope", """{"a":1} x""", "\"abc")) {
            check(Json.parseOrNull(s) == null, "should reject: $s")
        }
    }

    fun quoteEscapesSpecials() {
        val s = "a\"b\\c\nd\re\tf\u0001"
        val q = Json.quote(s)
        check(q == "\"a\\\"b\\\\c\\nd\\re\\tf\\u0001\"", "quote: $q")
        check(Json.parse(q) == s, "round trip")
    }

    fun stringifyIsCompactAndOrdered() {
        val m = LinkedHashMap<String, Any?>()
        m["command"] = "ls -la"
        m["n"] = 3.0
        m["f"] = 1.5
        m["ok"] = true
        m["x"] = null
        m["l"] = listOf("a", mapOf("k" to "v"))
        val s = Json.stringify(m)
        check(s == """{"command":"ls -la","n":3,"f":1.5,"ok":true,"x":null,"l":["a",{"k":"v"}]}""", s)
    }
}

fun main() {
    JsonTest.parsesNestedObjects()
    JsonTest.parsesEscapes()
    JsonTest.preservesKeyOrder()
    JsonTest.malformedReturnsNullOrThrowsJsonException()
    JsonTest.quoteEscapesSpecials()
    JsonTest.stringifyIsCompactAndOrdered()
}
