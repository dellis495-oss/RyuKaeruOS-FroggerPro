// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.pass.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

private const val PYTHON_KPV1_B64 =
    "S1BWMQEAAAPoAAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaG0GfNqlEmsR7C1j64UKVLxgf3u7EauxTu0QAWRf1KTMhp64tg66e1m66oZGg+25hXwMuSCarCLiMn7aFZ6B2S+OYULIZ9VE/ePTDZqK3kwFfGym/O9+FxAIctmVh7NKke2eTXlRpnaQYeBuaFLFXm+R3nFrbzab0nv9EJLD8BnYOAbPtz4T+cJ88gEo3dxjF/F4wP4cI5D0XuWA9rJ1ngqFn+a9j9wGy3b4pX/sAkKduzbi1t3RfQhdR80XADGccOQ0IDdaD4F5jYpnADZ8YMKX1xOGnBKSnZ0qJLkUNfLQjk8i6FzfnV9naiFmM39TpCGds3LyuNEM8eIz05zzJgP8+KGLYRS8aURr0eYgOBIGRm7vBnFjM0iAJgu1hPd6OmNVF5F2RLddSKsrmy0l5s9pPBR+++Pc9rPBdD0AM1ea/oteHWYqiMhVeRH8yCmbvN57XPEJqsqk76g6T2JcekA7s3kOysA17Gw6g3Lustxobz9ooAX3Wk0LK3XnK2vclIITxlkFBm0vbX1ODvpFI6HCSQU9/u6GAPV9Chb6XFMxW91h6biYOMWuBdej4peg9S3z8aPNkMglP8UHDXFyBtM1a/Z5hnilys/De57TTrZHeL1XxxLIxXzVyJ/O55NnxKyuEAHonNry9OVcnZw06hru8CTDEKXoJJgAUpRGfkQdZJHhmgpfns9/FnQ=="

fun main() {
    // 1. Cross-OS: decrypt blob created by Python kaeru_pass_core.py
    val pyBlob = Base64.getDecoder().decode(PYTHON_KPV1_B64)
    val fromPy = PassVaultCodec.decrypt(pyBlob, "cross-os-passphrase")
    check(fromPy.name == "CrossOS Pass") { "name mismatch: ${fromPy.name}" }
    check(fromPy.entries.size == 1)
    val e = fromPy.entries[0]
    check(e.title == "GitHub")
    check(e.username == "reaper")
    check(e.password == "p@ss\"word,1") { "password mismatch: ${e.password}" }
    check(e.notes == "line1\nline2")
    check(e.group == "Dev")
    check(e.tags == listOf("git", "2fa"))

    // 2. Tamper & wrong-passphrase rejection
    val wrong = runCatching { PassVaultCodec.decrypt(pyBlob, "wrong-pass") }
    check(wrong.isFailure) { "wrong passphrase must fail" }
    val badHdr = pyBlob.copyOf().also { it[8] = (it[8].toInt() xor 1).toByte() }
    check(runCatching { PassVaultCodec.decrypt(badHdr, "cross-os-passphrase") }.isFailure) { "tampered header must fail" }
    val badCt = pyBlob.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
    check(runCatching { PassVaultCodec.decrypt(badCt, "cross-os-passphrase") }.isFailure) { "tampered ciphertext must fail" }

    // 3. Default 200k iterations round-trip
    val v200 = PassVault(name = "200k Vault", entries = listOf(PassEntry(title = "Root", password = "pw")))
    val blob200 = PassVaultCodec.encrypt(v200, "master-200k")
    val iters = ByteBuffer.wrap(blob200, 5, 4).order(ByteOrder.BIG_ENDIAN).int
    check(iters == 600_000) { "expected 600000, got $iters" }
    check(PassVaultCodec.decrypt(blob200, "master-200k").entries.single().title == "Root")

    // 4. CSV + KeePass XML round-trip
    val csv = PassVaultCodec.exportCsv(fromPy)
    val parsedCsv = PassVaultCodec.importCsv(csv)
    check(parsedCsv.size == 1 && parsedCsv[0].password == "p@ss\"word,1")
    check(parsedCsv[0].tags == listOf("git", "2fa"))
    val xml = PassVaultCodec.exportKeePassXml(fromPy)
    val parsedXml = PassVaultCodec.importKeePassXml(xml)
    check(parsedXml.size == 1 && parsedXml[0].title == "GitHub" && parsedXml[0].group == "Dev")
    check(parsedXml[0].totpUri.startsWith("otpauth://totp/"))

    // 5. RFC 6238 TOTP vectors & otpauth:// parser (Base32 of "12345678901234567890")
    val rfcSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
    val (c8, rem8) = Totp.code(rfcSecret, timestampSeconds = 59L, digits = 8, algorithm = "SHA1")
    check(c8 == "94287082" && rem8 == 1) { "got $c8/$rem8" }
    val (c6, rem6) = Totp.code(rfcSecret, timestampSeconds = 1111111109L, digits = 6, algorithm = "SHA1")
    check(c6 == "081804" && rem6 == 1) { "got $c6/$rem6" }
    val (c6b, rem6b) = Totp.code(rfcSecret, timestampSeconds = 1111111111L, digits = 6, algorithm = "SHA1")
    check(c6b == "050471" && rem6b == 29) { "got $c6b/$rem6b" }
    val spec = Totp.parseOtpAuth("otpauth://totp/Kaeru:alice%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=Kaeru&digits=6&period=30")
    check(spec.issuer == "Kaeru" && spec.account == "alice@example.com")
    check("secret=JBSWY3DPEHPK3PXP" in spec.toUri())

    // 6. SSH key inspector
    val edPub = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl reaper@frogger"
    val ssh = SshInspector.inspect(edPub)
    check(ssh.keyType == "ssh-ed25519" && ssh.bits == 256 && ssh.fingerprintSha256.startsWith("SHA256:"))
    check(ssh.comment == "reaper@frogger" && !ssh.isPrivate)
    val priv = SshInspector.inspect("-----BEGIN OPENSSH PRIVATE KEY-----\nabc\n-----END OPENSSH PRIVATE KEY-----")
    check(priv.isPrivate && priv.warning.isNotEmpty())

    // 7. Password / diceware generator + entropy meter
    val (pw, pwBits) = PasswordGen.generatePassword(24, symbols = true, avoidAmbiguous = true)
    check(pw.length == 24 && pwBits > 100.0 && pw.none { it in PasswordGen.AMBIGUOUS })
    check(PasswordGen.tier(PasswordGen.generateDiceware(5).second) == "Fair") { "five short words are not a strong password" }
    check(PasswordGen.generateDiceware().second > 58.0) { "default phrase" }
    check(runCatching { PassVaultCodec.importKeePassXml("<!DOCTYPE x [<!ENTITY a SYSTEM \"file:///etc/hosts\">]><KeePassFile/>") }.isFailure) { "DOCTYPE" }
    check(runCatching { PassVaultCodec.importKeePassXml("<!doctype x><KeePassFile/>") }.isFailure) { "lowercase doctype" }
    val xmlCtrl = PassVaultCodec.exportKeePassXml(PassVault(entries = listOf(PassEntry(title = "Ctrl", notes = "a\u0000b\u0007c\nd"))))
    check('\u0000' !in xmlCtrl && '\u0007' !in xmlCtrl && PassVaultCodec.importKeePassXml(xmlCtrl).single().notes == "abc\nd") { "XML control char stripping" }
    val hugeLenBlob = Base64.getEncoder().encodeToString(byteArrayOf(0x7F, 0x7F, 0x7F, 0x7F, 0, 0, 0, 0))
    check(runCatching { SshInspector.inspect("ssh-ed25519 $hugeLenBlob overflow") }.isFailure) { "SSH length overflow" }
    val (phrase, dwBits) = PasswordGen.generateDiceware(5)
    check(phrase.split('-').size == 5 && dwBits > 35.0)
    val (weakB, weakT) = PasswordGen.estimateEntropy("aaaa")
    val (strongB, strongT) = PasswordGen.estimateEntropy("K9!vX2#pQ8\$mL4@zR7")
    check(weakT == "Weak" && weakB < 28.0)
    check((strongT == "Strong" || strongT == "Very Strong") && strongB >= 64.0)

    println("ALL KaeruPass core checks passed (including Python->Kotlin KPV1 vector)")
}
