// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

private fun check(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

private const val MIN = 60_000L
private const val TOKEN = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

private class Clock(var ms: Long = 1_000_000L) { fun now() = ms }

object LevelStateTest {
    fun raiseNeedsAuth() {
        val s = LevelState()
        check(s.current() == Level.OBSERVER, "default")
        check(!s.raise(Level.OPERATOR, false) && s.current() == Level.OBSERVER, "unauthenticated raise changed level")
        check(!s.raise(Level.PHONE_ADMIN, false) && s.current() == Level.OBSERVER, "unauthenticated jump")
        check(s.raise(Level.OPERATOR, true) && s.current() == Level.OPERATOR, "authenticated raise")
        check(s.raise(Level.OPERATOR, false) && s.current() == Level.OPERATOR, "same level is a no-op")
        check(s.raise(Level.OBSERVER, false) && s.current() == Level.OBSERVER, "raise to lower acts as lower")
    }

    fun lowerNeedsNone() {
        val s = LevelState(Level.CHROOT_ADMIN)
        s.lower(Level.OPERATOR)
        check(s.current() == Level.OPERATOR, "lowered")
        s.lower(Level.CHROOT_ADMIN)
        check(s.current() == Level.OPERATOR, "lower upward does nothing")
        s.lower(Level.OPERATOR)
        check(s.current() == Level.OPERATOR, "lower to same does nothing")
    }

    fun phoneAdminExpiresToChrootAdminAfter15Min() {
        val c = Clock()
        val s = LevelState(now = c::now)
        check(s.raise(Level.PHONE_ADMIN, true), "raise")
        check(s.current() == Level.PHONE_ADMIN && s.phoneAdminRemainingMs() == 15 * MIN, "start")
        c.ms += 15 * MIN - 1
        check(s.current() == Level.PHONE_ADMIN && s.phoneAdminRemainingMs() == 1L, "just before")
        c.ms += 1
        check(s.current() == Level.CHROOT_ADMIN && s.phoneAdminRemainingMs() == 0L, "expired")
        c.ms += 60 * MIN
        check(s.current() == Level.CHROOT_ADMIN, "stays chroot admin")
        check(!s.raise(Level.PHONE_ADMIN, false), "re-raise needs auth")
        check(s.raise(Level.PHONE_ADMIN, true) && s.phoneAdminRemainingMs() == 15 * MIN, "fresh window")
    }

    fun phoneAdminWindowRules() {
        val c = Clock()
        val s = LevelState(phoneAdminMinutes = 2, now = c::now)
        s.raise(Level.PHONE_ADMIN, true)
        c.ms += MIN
        check(s.raise(Level.PHONE_ADMIN, false) && s.phoneAdminRemainingMs() == MIN, "unauthenticated re-raise must not extend")
        check(s.raise(Level.PHONE_ADMIN, true) && s.phoneAdminRemainingMs() == 2 * MIN, "authenticated re-raise resets")
        s.lower(Level.CHROOT_ADMIN)
        check(s.phoneAdminRemainingMs() == 0L, "no remaining when lowered")
        s.raise(Level.PHONE_ADMIN, true)
        check(s.phoneAdminRemainingMs() == 2 * MIN, "restarted after lower and raise")
        check(LevelState(Level.PHONE_ADMIN, 3, c::now).phoneAdminRemainingMs() == 3 * MIN, "initial phone admin has a deadline")
        for (bad in listOf(0, -5)) {
            val ok = try { LevelState(phoneAdminMinutes = bad); true } catch (e: IllegalArgumentException) { false }
            check(!ok, "accepted minutes=$bad")
        }
    }

    fun phoneShellDeniedAfterExpiry() {
        val c = Clock()
        val state = LevelState(now = c::now)
        state.raise(Level.PHONE_ADMIN, true)
        val host = object : McpHost by FakeHost(Level.PHONE_ADMIN) {
            val calls = mutableListOf<String>()
            override fun level() = state.current()
            override suspend fun approve(a: Approval): Boolean {
                calls += "approve"
                c.ms += 16 * MIN   // the card stays open past the deadline, then the user approves
                return true
            }
            override suspend fun phoneShell(command: String): String { calls += "phoneShell:$command"; return "out" }
        }
        val h = McpHandler(TOKEN, host)
        val r = runSuspend {
            h.handle("Bearer $TOKEN", """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"phone_shell","arguments":{"command":"id"}}}""")
        }
        val res = (Json.parse(r.second!!) as Map<*, *>)["result"] as Map<*, *>
        check(res["isError"] == true, "must be an error: ${r.second}")
        check(host.calls == listOf("approve"), "command ran after expiry: ${host.calls}")
        check(state.current() == Level.CHROOT_ADMIN, "level")
    }
}

fun main() {
    LevelStateTest.raiseNeedsAuth()
    LevelStateTest.lowerNeedsNone()
    LevelStateTest.phoneAdminExpiresToChrootAdminAfter15Min()
    LevelStateTest.phoneAdminWindowRules()
    LevelStateTest.phoneShellDeniedAfterExpiry()
}
