// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.privacyaudit

import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate

/**
 * Certificates this phone trusts for encrypted connections. One that was added later (by a person,
 * a work profile or a proxy tool) can let its owner read traffic, so those are listed. A certificate
 * put into the system's own store with root looks built in and is not found by this check.
 */
object CertAudit {
    data class Cert(val alias: String, val subject: String, val notAfterMs: Long, val sha256: String) {
        val name: String get() = field("CN") ?: field("O") ?: subject.ifBlank { alias }
        fun expired(now: Long): Boolean = notAfterMs < now

        /** One field of a certificate name; the value may be quoted or have \\ before a comma. */
        private fun field(key: String): String? =
            Regex("(?:^|,)\\s*$key=(\"[^\"]*\"|(?:\\\\.|[^,\\\\])*)").find(subject)?.groupValues?.get(1)
                ?.trim('"')?.replace(Regex("\\\\(.)"), "$1")?.trim()?.takeIf { it.isNotEmpty() }
    }

    data class Review(val added: List<Cert>, val builtIn: Int) {
        /** No certificates at all means the store could not be read, which is not a good result. */
        val unreadable: Boolean get() = added.isEmpty() && builtIn == 0
        val warn: Boolean get() = unreadable || added.isNotEmpty()
        val summary: String get() = when {
            unreadable -> "Could not read the certificate store"
            added.isEmpty() -> "None added ($builtIn built in)"
            added.size == 1 -> "1 added certificate"
            else -> "${added.size} added certificates"
        }
    }

    fun review(certs: List<Cert>?, now: Long): Review {
        val all = certs.orEmpty()
        val added = all.filter { it.alias.startsWith("user:") }
        return Review(added.sortedBy { it.expired(now) }, all.size - added.size)
    }

    fun read(): List<Cert>? = runCatching {
        val store = KeyStore.getInstance("AndroidCAStore").apply { load(null, null) }
        store.aliases().toList().mapNotNull { alias ->
            val cert = store.getCertificate(alias) as? X509Certificate ?: return@mapNotNull null
            val hash = MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }
            Cert(alias, cert.subjectX500Principal.name, cert.notAfter.time, hash)
        }
    }.getOrNull()
}
