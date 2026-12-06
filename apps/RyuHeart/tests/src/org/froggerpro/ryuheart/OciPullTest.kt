// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.URL

/** The exact pinned parrotsec/core arm64 manifest (672 bytes, LF, no trailing newline). */
private const val PARROT_MANIFEST_JSON = """{
  "schemaVersion": 2,
  "mediaType": "application/vnd.oci.image.manifest.v1+json",
  "config": {
    "mediaType": "application/vnd.oci.image.config.v1+json",
    "digest": "sha256:968cdd4084aacdf13f1863117058a72a7bd3651dfa5720f1c109b54af6932b22",
    "size": 1113
  },
  "layers": [
    {
      "mediaType": "application/vnd.oci.image.layer.v1.tar+gzip",
      "digest": "sha256:4a63d5085b05963d6a329a1aba292f71abb5480c8c7d3e7b2563626aec906c70",
      "size": 186958553
    },
    {
      "mediaType": "application/vnd.oci.image.layer.v1.tar+gzip",
      "digest": "sha256:891080a2ab04955b4f9d1850e52a9dd36a73a580d55dc5c8911cb6cc2176a6b0",
      "size": 4615
    }
  ]
}"""

@RunWith(AndroidJUnit4::class)
class OciPullTest {
    private val pinned = PARROT_MANIFEST_JSON.toByteArray(Charsets.UTF_8)
    private val pin = OciPull.PARROT_MANIFEST_DIGEST
    private fun pinOf(b: ByteArray) = "sha256:" + OciPull.sha256Hex(b)
    private fun manifest(layerType: String, digest: String) =
        """{"schemaVersion":2,"mediaType":"application/vnd.oci.image.manifest.v1+json","config":{"mediaType":"application/vnd.oci.image.config.v1+json","digest":"sha256:${"a".repeat(64)}","size":1},"layers":[{"mediaType":"$layerType","digest":"$digest","size":5}]}""".toByteArray()

    @Test fun fixtureHashesToPin() {
        assertEquals(672, pinned.size)
        assertEquals(pin.removePrefix("sha256:"), OciPull.sha256Hex(pinned))
    }

    @Test fun parsesPinnedManifestLayersInOrder() {
        val l = OciPull.parseManifest(pinned, pin)
        assertEquals(2, l.size)
        assertEquals("sha256:4a63d5085b05963d6a329a1aba292f71abb5480c8c7d3e7b2563626aec906c70", l[0].digest)
        assertEquals(186958553L, l[0].size)
        assertEquals("4a63d5085b05963d6a329a1aba292f71abb5480c8c7d3e7b2563626aec906c70.tar.gz", l[0].fileName)
        assertEquals("sha256:891080a2ab04955b4f9d1850e52a9dd36a73a580d55dc5c8911cb6cc2176a6b0", l[1].digest)
        assertEquals(4615L, l[1].size)
        assertEquals(l.joinToString("") { it.fileName + "\n" }, OciPull.layersFileText(l))
    }

    @Test fun rejectsBytesThatDoNotMatchPin() {
        assertThrows(OciPull.PullException::class.java) { OciPull.parseManifest(pinned + ' '.code.toByte(), pin) }
    }

    @Test fun rejectsIndex() {
        val b = """{"schemaVersion":2,"mediaType":"application/vnd.oci.image.index.v1+json","manifests":[]}""".toByteArray()
        assertThrows(OciPull.PullException::class.java) { OciPull.parseManifest(b, pinOf(b)) }
    }

    @Test fun rejectsZstdLayer() {
        val b = manifest("application/vnd.oci.image.layer.v1.tar+zstd", "sha256:" + "b".repeat(64))
        assertThrows(OciPull.PullException::class.java) { OciPull.parseManifest(b, pinOf(b)) }
    }

    @Test fun rejectsMalformedDigest() {
        for (d in listOf("sha256:../../etc/passwd", "sha512:" + "b".repeat(64), "sha256:" + "b".repeat(63), "sha256:" + "B".repeat(64))) {
            val b = manifest("application/vnd.oci.image.layer.v1.tar+gzip", d)
            assertThrows(d, OciPull.PullException::class.java) { OciPull.parseManifest(b, pinOf(b)) }
        }
    }

    @Test fun authHeaderOnlyGoesToOriginalHost() {
        val h = mapOf("Authorization" to "Bearer t", "Accept" to "x")
        assertEquals(h, OciPull.headersForHop("registry-1.docker.io", URL("https://registry-1.docker.io/v2/parrotsec/core/blobs/x"), h))
        assertTrue(OciPull.headersForHop("registry-1.docker.io", URL("https://production.cloudflare.docker.com/r?sig=1"), h).isEmpty())
    }

    @Test fun messagesForRateLimitAndMissingPin() {
        assertEquals("Docker Hub is rate-limiting this network. Try again later or on another network.", OciPull.messageFor(429))
        assertEquals("The pinned Parrot image is no longer on Docker Hub; RyuHeart needs an update.", OciPull.messageFor(404))
        assertEquals("Docker Hub returned HTTP 500.", OciPull.messageFor(500))
    }

    @Test fun retryOn401RefreshesOnce() {
        var calls = 0
        var refreshed = 0
        val r = OciPull.retryOn401({ refreshed++ }) {
            calls++
            if (calls == 1) throw HttpStatusException(401, "u")
            "ok"
        }
        assertEquals("ok", r)
        assertEquals(1, refreshed)
        assertEquals(2, calls)
    }

    @Test fun retryOn401GivesUpOnSecond401() {
        assertThrows(HttpStatusException::class.java) { OciPull.retryOn401({}) { throw HttpStatusException(401, "u") } }
    }

    @Test fun retryOn401LeavesOtherCodesAlone() {
        var refreshed = 0
        assertThrows(HttpStatusException::class.java) { OciPull.retryOn401({ refreshed++ }) { throw HttpStatusException(404, "u") } }
        assertEquals(0, refreshed)
    }
}
