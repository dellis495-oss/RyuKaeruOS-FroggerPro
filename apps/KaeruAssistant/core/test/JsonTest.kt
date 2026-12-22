// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

private fun check(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

object JsonTest {
    fun numbersRoundTripByteIdentical() {
        for (j in listOf("""{"n":1000000000000000}""", """{"n":12345678901234567890}""", """{"n":1.0E-4}""", """{"n":-0.5}""", """{"n":3}""", """{"n":1e999}""", """{"n":[1E+2,-0]}""")) {
            val s = Json.stringify(Json.parse(j))
            check(s == j, "round trip: $j -> $s")
        }
        check((Json.parse("3") as Number).toLong() == 3L, "toLong")
    }

    fun strictUnicodeEscapes() {
        for (s in listOf("\"\\u12\"", "\"\\uZZZZ\"", "\"\\u+041\"", "\"\\u-041\"", "\"\\u00")) {
            check(Json.parseOrNull(s) == null, "should reject: $s")
        }
        check(Json.parse("\"\\u0041\"") == "A", "valid \\u")
    }

    fun depthCap() {
        fun nest(n: Int) = "[".repeat(n) + "]".repeat(n)
        check(Json.parseOrNull(nest(100)) != null, "100 deep parses")
        check(Json.parseOrNull(nest(101)) == null, "101 deep rejected")
        check(Json.parseOrNull("{\"a\":".repeat(101) + "1" + "}".repeat(101)) == null, "101 objects rejected")
        check(Json.parseOrNull(nest(100000)) == null, "very deep rejected")
    }

    fun parsesNestedObjects() {
        val v = Json.parse("""{"a":{"b":[1,2.5,{"c":null}],"d":true},"e":false}""") as Map<*, *>
        val a = v["a"] as Map<*, *>
        val b = a["b"] as List<*>
        check((b[0] as Number).toDouble() == 1.0 && (b[1] as Number).toDouble() == 2.5, "numbers: $b")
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

object JsonFixTest {
    fun quoteEscapesUnpairedSurrogates() {
        check(Json.quote("a\ud800b") == "\"a\\ud800b\"", Json.quote("a\ud800b"))
        check(Json.quote("\udc00") == "\"\\udc00\"", "lone low")
        check(Json.quote("\ud800") == "\"\\ud800\"", "trailing high")
        check(Json.quote("\ud83d\ude00") == "\"\ud83d\ude00\"", "pair kept raw")
        check(Json.stringify(Json.parse("\"\\ud800\"")) == "\"\\ud800\"", "round trip")
    }

    fun numberGrammarIsStrict() {
        for (n in listOf("0", "-0", "1", "10.5", "-1.5e+3", "2E-2", "0.1")) check(Json.parseOrNull(n) != null, "accept $n")
        for (n in listOf("01", "1.", "-.5", ".5", "+1", "1e", "1e+", "--1", "-", "00", "1.e3")) check(Json.parseOrNull(n) == null, "reject $n")
    }
}

fun main() {
    JsonFixTest.quoteEscapesUnpairedSurrogates()
    JsonFixTest.numberGrammarIsStrict()
    JsonTest.numbersRoundTripByteIdentical()
    JsonTest.strictUnicodeEscapes()
    JsonTest.depthCap()
    JsonTest.parsesNestedObjects()
    JsonTest.parsesEscapes()
    JsonTest.preservesKeyOrder()
    JsonTest.malformedReturnsNullOrThrowsJsonException()
    JsonTest.quoteEscapesSpecials()
    JsonTest.stringifyIsCompactAndOrdered()
}
