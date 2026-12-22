// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

private fun assertRedactor(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

object ReportRedactorTest {
    fun redactsTokensSecretsAndIdentifiers() {
        val sample = """
            Authorization: Bearer secretToken1234567890
            key=sk-ant-api03-abcdefghijklmnop
            email=alice@example.org mac=aa:bb:cc:dd:ee:ff
            ip=192.168.1.42 loop=127.0.0.1
            file=/storage/emulated/0/Download/private-notes.txt
            imei=356938035643809
            ssid=MyHomeWifi psk=SuperSecretPass
        """.trimIndent()
        val out = ReportRedactor.redact(sample)
        assertRedactor(!out.contains("secretToken1234567890"), "bearer leaked: $out")
        assertRedactor(!out.contains("sk-ant-api03"), "anthropic key leaked: $out")
        assertRedactor(!out.contains("alice@example.org"), "email leaked: $out")
        assertRedactor(!out.contains("aa:bb:cc:dd:ee:ff"), "mac leaked: $out")
        assertRedactor(!out.contains("192.168.1.42"), "ip leaked: $out")
        assertRedactor(out.contains("127.0.0.1"), "loopback should stay: $out")
        assertRedactor(!out.contains("private-notes.txt"), "user path leaked: $out")
        assertRedactor(!out.contains("356938035643809"), "imei leaked: $out")
        assertRedactor(!out.contains("MyHomeWifi") && !out.contains("SuperSecretPass"), "wifi leaked: $out")
    }
}

fun main() {
    ReportRedactorTest.redactsTokensSecretsAndIdentifiers()
}
