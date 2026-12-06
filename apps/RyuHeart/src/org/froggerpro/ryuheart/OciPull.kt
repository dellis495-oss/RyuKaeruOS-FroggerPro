// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Minimal anonymous Docker Hub (OCI registry) client: pulls the gzip layers of ONE image pinned
// by its manifest digest. Trust chain: pin in the APK -> manifest bytes -> layer digests -> layer
// bytes, every step sha256-checked. Used for the one-tap Parrot chroot (rooted and PRoot).
package org.froggerpro.ryuheart

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object OciPull {
    const val PARROT_REPO = "parrotsec/core"

    /**
     * The arm64 image manifest of parrotsec/core. Keep in sync with PARROT_DIGEST in
     * frogger-build/fetch-parrot-rootfs.sh (the PC path) — bump both together.
     */
    const val PARROT_MANIFEST_DIGEST = "sha256:f5f466de9e670eb65ca645b9c33d8340b64fac9abce801884834395819c0ef76"

    const val REGISTRY_HOST = "registry-1.docker.io"
    const val MANIFEST_ACCEPT =
        "application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json"

    /** Android's toybox tar reads gzip only; anything else (e.g. zstd) is refused up front. */
    val GZIP_LAYER_TYPES: Set<String> = setOf(
        "application/vnd.oci.image.layer.v1.tar+gzip",
        "application/vnd.docker.image.rootfs.diff.tar.gzip",
    )

    private val INDEX_TYPES = setOf(
        "application/vnd.oci.image.index.v1+json",
        "application/vnd.docker.distribution.manifest.list.v2+json",
    )
    private val DIGEST_RE = Regex("^sha256:[0-9a-f]{64}$")

    data class Layer(val digest: String, val size: Long) {
        val hex: String get() = digest.removePrefix("sha256:")
        val fileName: String get() = "$hex.tar.gz"
    }

    class PullException(message: String) : IllegalStateException(message)

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Check [body] hashes to [pin] and return its gzip layers in order. */
    fun parseManifest(body: ByteArray, pin: String): List<Layer> {
        if ("sha256:" + sha256Hex(body) != pin) throw PullException("Image manifest does not match the pinned digest")
        val json = try {
            JSONObject(String(body, Charsets.UTF_8))
        } catch (e: Exception) {
            throw PullException("Image manifest is not valid JSON")
        }
        if (json.optString("mediaType") in INDEX_TYPES || json.has("manifests")) {
            throw PullException("Pinned digest is an image index, not an image manifest")
        }
        val arr = json.optJSONArray("layers") ?: throw PullException("Image manifest has no layers")
        if (arr.length() == 0) throw PullException("Image manifest has no layers")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val type = o.optString("mediaType")
            val digest = o.optString("digest")
            val size = o.optLong("size", -1L)
            if (type !in GZIP_LAYER_TYPES) throw PullException("Unsupported layer type: $type")
            if (!DIGEST_RE.matches(digest)) throw PullException("Bad layer digest: $digest")
            if (size <= 0) throw PullException("Bad layer size for $digest")
            Layer(digest, size)
        }
    }

    /** The "layers" file parrot-create.sh reads: one file name per line, in order. */
    fun layersFileText(layers: List<Layer>): String = layers.joinToString("") { it.fileName + "\n" }

    /** Custom headers for one request hop: only while still talking to the original host. */
    fun headersForHop(originalHost: String, url: URL, headers: Map<String, String>): Map<String, String> =
        if (url.host.equals(originalHost, ignoreCase = true)) headers else emptyMap()

    fun messageFor(code: Int): String = when (code) {
        429 -> "Docker Hub is rate-limiting this network. Try again later or on another network."
        404 -> "The pinned Parrot image is no longer on Docker Hub; RyuHeart needs an update."
        else -> "Docker Hub returned HTTP $code."
    }

    /** Run [block]; on one HTTP 401 (expired token) call [refreshToken] and run it once more. */
    fun <T> retryOn401(refreshToken: () -> Unit, block: () -> T): T = try {
        block()
    } catch (e: HttpStatusException) {
        if (e.code != 401) throw e
        refreshToken()
        block()
    }

    /**
     * Download every layer of [repo]@[pin] into [destDir] (emptied first), verify each, write
     * destDir/layers, and return the layer files in order. Blocking: call on Dispatchers.IO.
     */
    fun pullLayers(
        repo: String,
        pin: String,
        destDir: File,
        label: String,
        onProgress: (String) -> Unit,
    ): List<File> {
        destDir.deleteRecursively()
        if (!destDir.mkdirs()) throw PullException("Cannot create ${destDir.absolutePath}")
        try {
            var token = fetchToken(repo)
            fun auth() = mapOf("Authorization" to "Bearer $token", "Accept" to MANIFEST_ACCEPT)
            val refresh = { token = fetchToken(repo) }

            onProgress("Fetching the pinned Parrot image manifest…")
            val manifestFile = File(destDir, "manifest.json")
            retryOn401(refresh) {
                StandaloneBootstrap.downloadPublic("https://$REGISTRY_HOST/v2/$repo/manifests/$pin", manifestFile, headers = auth())
            }
            val layers = parseManifest(manifestFile.readBytes(), pin)
            manifestFile.delete()

            val files = layers.mapIndexed { i, layer ->
                val n = layers.size
                val f = File(destDir, layer.fileName)
                retryOn401(refresh) {
                    StandaloneBootstrap.downloadPublic(
                        "https://$REGISTRY_HOST/v2/$repo/blobs/${layer.digest}", f,
                        onBytes = { got, total -> onProgress(StandaloneBootstrap.formatProgress("$label ${i + 1}/$n", got, total)) },
                        headers = auth(),
                    )
                }
                if (f.length() != layer.size) {
                    f.delete()
                    throw PullException("Size mismatch for Parrot layer ${i + 1} of $n")
                }
                onProgress("Verifying Parrot layer ${i + 1}/$n (SHA-256)…")
                if (StandaloneBootstrap.digestPublic(f, "SHA-256") != layer.hex) {
                    f.delete()
                    throw PullException("SHA-256 mismatch for Parrot layer ${i + 1} of $n")
                }
                f
            }
            File(destDir, "layers").writeText(layersFileText(layers))
            return files
        } catch (e: HttpStatusException) {
            throw PullException(messageFor(e.code))
        }
    }

    /** Anonymous pull token, read in memory only: never written to disk or logged. */
    private fun fetchToken(repo: String): String {
        val url = "https://auth.docker.io/token?service=registry.docker.io&scope=repository:$repo:pull"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 25_000
            readTimeout = 60_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "RyuHeart/1.0")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw HttpStatusException(code, url)
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            return json.optString("token").ifEmpty { json.optString("access_token") }
                .ifEmpty { throw PullException("Docker Hub gave no token") }
        } finally {
            conn.disconnect()
        }
    }
}
