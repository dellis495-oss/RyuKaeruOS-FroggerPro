// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.calculator.core

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Exact decimal calculator. Accepts + - × ÷ (also * /), brackets and percent. */
object CalcEngine {
    const val MAX_LENGTH = 200
    private const val SHOWN_DIGITS = 14
    private const val MAX_WHOLE_DIGITS = 20
    private val MC = MathContext(34, RoundingMode.HALF_EVEN)
    private val HUNDRED = BigDecimal(100)

    /** The result as shown on the display, or null when [expr] is not a complete calculation. */
    fun evaluate(expr: String): String? {
        if (expr.isBlank() || expr.length > MAX_LENGTH) return null
        return try {
            Parser(expr.filterNot { it == ' ' }).run().let(::format)
        } catch (_: ArithmeticException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun format(value: BigDecimal): String {
        if (value.signum() == 0) return "0"
        val exact = value.stripTrailingZeros()
        if (exact.scale() <= 0 && exact.precision() - exact.scale() <= MAX_WHOLE_DIGITS) return exact.toPlainString()
        val v = exact.round(MathContext(SHOWN_DIGITS, RoundingMode.HALF_UP)).stripTrailingZeros()
        val exponent = v.precision() - v.scale() - 1
        return if (exponent in -10 until MAX_WHOLE_DIGITS) v.toPlainString() else v.toString()
    }

    /** [percent] marks a bare `10%`, which means "10% of the left side" after + and -. */
    private class Term(val value: BigDecimal, val percent: Boolean)

    private class Parser(private val s: String) {
        private var p = 0

        fun run(): BigDecimal {
            val v = sum()
            require(p == s.length) { "unexpected character" }
            return v
        }

        private fun peek(): Char = if (p < s.length) s[p] else '\u0000'

        private fun sum(): BigDecimal {
            var left = product().value
            while (true) {
                val sign = when (peek()) {
                    '+' -> 1
                    '-', '−' -> -1
                    else -> return left
                }
                p++
                val right = product()
                val amount = if (right.percent) left.multiply(right.value, MC) else right.value
                left = if (sign > 0) left.add(amount, MC) else left.subtract(amount, MC)
            }
        }

        private fun product(): Term {
            var left = factor()
            while (true) {
                val c = peek()
                when {
                    c == '×' || c == '*' -> { p++; left = Term(left.value.multiply(factor().value, MC), false) }
                    c == '÷' || c == '/' -> { p++; left = Term(left.value.divide(factor().value, MC), false) }
                    c == '(' -> left = Term(left.value.multiply(factor().value, MC), false)
                    else -> return left
                }
            }
        }

        private fun factor(): Term {
            when (peek()) {
                '-', '−' -> { p++; val f = factor(); return Term(f.value.negate(), f.percent) }
                '+' -> { p++; return factor() }
            }
            var v = if (peek() == '(') {
                p++
                val inner = sum()
                // An open bracket at the end is closed for the user.
                if (p < s.length) { require(peek() == ')') { "bracket" }; p++ }
                inner
            } else {
                number()
            }
            var percent = false
            while (peek() == '%') { p++; v = v.divide(HUNDRED, MC); percent = true }
            return Term(v, percent)
        }

        private fun number(): BigDecimal {
            val start = p
            var digits = 0
            var dots = 0
            while (p < s.length && (s[p] in '0'..'9' || s[p] == '.')) {
                if (s[p] == '.') dots++ else digits++
                p++
            }
            require(digits > 0 && dots <= 1) { "number" }
            return BigDecimal(s.substring(start, p))
        }
    }
}
