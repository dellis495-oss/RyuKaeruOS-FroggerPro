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

    fun redactsJsonAndQuotedValues() {
        val sample = """{"site": "Grandma house", "ssid": "My \"Home\" Net", "password":"two words", "wifi_psk_token": 'x y',
            "api_key" : "abc", "rssi": -50, "security": "WPA2", "addr": "fe80::1ff:fe23:4567:890a", "lo": "::1"}
            SSID: Corner Cafe Guest, channel: 6
            ssid=Two Words security=WPA2 passphrase="correct horse"
        """
        val out = ReportRedactor.redact(sample)
        for (secret in listOf("Grandma", "Home", "Net\"", "two words", "x y", "abc", "fe80", "Corner", "Cafe", "Two Words", "correct horse")) {
            assertRedactor(!out.contains(secret), "$secret leaked: $out")
        }
        for (kept in listOf("\"rssi\": -50", "\"security\": \"WPA2\"", "channel: 6", "security=WPA2", "\"lo\": \"::1\"")) {
            assertRedactor(out.contains(kept), "$kept should stay: $out")
        }
        assertRedactor(ReportRedactor.redact(out) == out, "redacting twice changes the text: $out")
    }
}

fun main() {
    ReportRedactorTest.redactsJsonAndQuotedValues()
    ReportRedactorTest.redactsTokensSecretsAndIdentifiers()
}
