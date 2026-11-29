// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.files

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VaultTest {
    @Test fun parsesKaeruVaultList() {
        val out = """
            [kaeru-vault] something logged
            work                     1.0G  OPEN (/data/local/kaeru/mnt/work)
            notes                     64M  LOCKED
            old_one                   32M  MAPPED (unmounted)
            bad name                  1G   LOCKED
        """.trimIndent()
        val v = CryptoOps.parseVaultList(out)
        assertEquals(listOf("work", "notes", "old_one"), v.map { it.name })
        assertEquals(CryptoOps.Vault.State.OPEN, v[0].state)
        assertEquals("/data/local/kaeru/mnt/work", v[0].mountPoint)
        assertEquals("1.0G", v[0].size)
        assertEquals(CryptoOps.Vault.State.LOCKED, v[1].state)
        assertNull(v[1].mountPoint)
        assertEquals(CryptoOps.Vault.State.MAPPED, v[2].state)
    }

    @Test fun emptyListMessage() {
        assertTrue(CryptoOps.parseVaultList("No encrypted vaults in /data/local/kaeru/vaults.").isEmpty())
    }

    @Test fun vaultNamesMatchKaeruVault() {
        for (ok in listOf("work", "a", "Notes_2026", "my-vault")) assertTrue(ok, CryptoOps.validVaultName(ok))
        for (bad in listOf("", "has space", "x;rm", "../up", "a".repeat(33))) assertFalse(bad, CryptoOps.validVaultName(bad))
    }
}
