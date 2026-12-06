# Parrot One-Tap Setup Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Parrot gets Kali's one-tap Bootstrap button, both with root (a loop-image chroot) and without root (PRoot), in both the ROM app and the standalone APK. The app pulls the pinned `parrotsec/core` arm64 image straight from Docker Hub, so no PC is needed.

**Architecture:**
- A small Kotlin registry client (`OciPull`) fetches the pinned manifest and its gzip layers, checking every sha256.
- A new POSIX shell helper (`oci-apply-layers.sh`) applies the layers in order and honors OCI whiteouts. The rooted path uses it inside `parrot-create.sh`, which gains a layer-directory input; the rootless path uses it from `ProotRuntime`.
- The `rootOnly` gate goes away. The Tor privacy card stays root-only.

**Tech Stack:** Kotlin and Jetpack Compose (RyuHeart, Soong `android_app`), `org.json`, `HttpURLConnection`, POSIX `sh` with Android toybox, AndroidX instrumentation tests (RyuHeartTests).

**Spec:** `docs/superpowers/specs/2026-12-03-parrot-one-tap-design.md`. All paths below are relative to `device/nothing/FroggerPro/` unless marked otherwise.

## Global Constraints

- Image pin: `sha256:f5f466de9e670eb65ca645b9c33d8340b64fac9abce801884834395819c0ef76`; repo `parrotsec/core`; registry host `registry-1.docker.io`.
- Token URL: `https://auth.docker.io/token?service=registry.docker.io&scope=repository:parrotsec/core:pull`.
- Accept header: `application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json`.
- Allowed layer types, exactly: `application/vnd.oci.image.layer.v1.tar+gzip` and `application/vnd.docker.image.rootfs.diff.tar.gzip`.
- `Authorization` is sent only to the request's original host. The token is never logged, never put in an exception message, and never written to disk.
- With root: staging dir `/data/local/chroots/parrot-oci`, image size `32G` sparse.
- Without root: build in `filesDir/proot/parrot.partial`, then rename to `filesDir/proot/parrot`.
- Copy, exactly:
  - "Bootstrap Parrot (190 MB)"
  - "Starts at 32G sparse · official Parrot core arm64 image from Docker Hub (~190 MB, pinned digest, SHA-256 verified)."
  - "Rootless PRoot · official Parrot core arm64 image (~190 MB, pinned digest, SHA-256 verified) · runs with zero root."
  - "Tor privacy (AnonSurf) needs root."
  - "Docker Hub is rate-limiting this network. Try again later or on another network."
  - "The pinned Parrot image is no longer on Docker Hub; RyuHeart needs an update."
- Anything a test calls must be `public`, not `internal`: tests are a separate module. Add `-keep` rules to `apps/RyuHeart/proguard.flags` as the tasks say.
- Don't commit unless the user asks. `Chroots.kt` (BlackArch signers) and `BoardConfig.mk` (Wi-Fi) already have uncommitted user work. Build on top of it; never revert or stash it.
- Don't change `ShizukuBridge.kt`.
- `apps/RyuHeart/assets/scripts/*` are relative symlinks. Create them in WSL with `ln -s`, never from Windows.
- Don't reboot or flash the phone. Test changed scripts from `/data/local/tmp/parrotfix/`; never remount `/system_ext`.
- Ask the user before deleting any chroot image you didn't create in this plan.
- Run only one Soong build at a time. The build host is WSL kali with 15 GB RAM, and the user runs their own builds there. Start one only when `pgrep -af soong_build` prints nothing. If builds are slow, you may batch the "fails" builds of Tasks 3–6 into one build, and the "passes" builds into another.

### Build and test commands

```bash
# WSL kali (wsl.exe -d kali-linux). `m` is a shell function, so it runs inside bash -c.
cd /mnt/frogger/FroggerPro && frogger-build/mem-limit.sh bash -c \
  'unset -f grep; source build/envsetup.sh && breakfast FroggerPro user && m RyuHeart RyuHeartTests'
```

```bash
# Windows Git Bash (adb lives here); phone serial 003383663003343
export MSYS_NO_PATHCONV=1
P=//wsl.localhost/kali-linux/mnt/wsl/PHYSICALDRIVE1/FroggerPro/out/target/product/FroggerPro
adb install -r "$P/system_ext/app/RyuHeart/RyuHeart.apk"
adb install -r -t "$(find "$P/testcases/RyuHeartTests" -name '*.apk' | head -1)"
adb shell am instrument -w -e class org.froggerpro.ryuheart.<Class> \
  org.froggerpro.ryuheart.tests/androidx.test.runner.AndroidJUnitRunner
```

A run passes when its output ends with `OK (N tests)`.

## Review Focus

1. **The token expires mid-pull.** Layer 1 (187 MB) can take longer than the token's lifetime on mobile data, so the next request gets a 401. Expected: refresh the token once and continue. If a second 401 comes, fail with the HTTP error. Tests: Task 3 `retryOn401RefreshesOnce`, `retryOn401GivesUpOnSecond401`.
2. **A whiteout whose parent path is a symlink pointing outside the rootfs.** Run as root, that `rm -rf` would delete the phone's own files. Expected: the helper refuses the layer and touches nothing outside the rootfs. Test: Task 1 case `symlink_escape`.
3. **Bootstrap fails partway** (network drop, bad layer, failed extract). Expected: no 190 MB left in `/data/local/chroots/parrot-oci`, no `parrot.img`, and nothing at `filesDir/proot/parrot` that looks installed. Tests: Task 4 `parrotCreateCmdRemovesStagingEvenOnFailure`, Task 5 `parrotExtractCmdRenamesOnlyAfterApt`, Task 2 Step 4 corrupted-layer run.
4. **A standalone APK on an older KaeruOS ROM** whose `/system_ext/bin/parrot-create.sh` only takes tarballs. Expected: the app uses the `/data/local/chroots` copy that has layer support; if neither copy has it, a clear error and nothing runs. Test: Task 4 `chooseParrotCreatePicksAScriptWithLayerSupport`.
5. **A manifest or digest that isn't what we expect** (an index, a zstd layer, a digest like `sha256:../../x`). The digest becomes a file name. Expected: rejected before any download. Tests: Task 3 `rejectsIndex`, `rejectsZstdLayer`, `rejectsMalformedDigest`.

---

### Task 1: `oci-apply-layers.sh` layer helper

**Files:**
- Create: `chroots/oci-apply-layers.sh`
- Create: `chroots/tests/oci-apply-layers-test.sh`
- Modify: `chroots/Android.bp`. Add `sh_binary { name: "frogger_oci_apply_layers", src: "oci-apply-layers.sh", filename: "oci-apply-layers.sh", system_ext_specific: true }` after `frogger_parrot_create`, and add `"frogger_oci_apply_layers"` to `frogger_chroot_firstboot.required`.
- Create symlink: `apps/RyuHeart/assets/scripts/oci-apply-layers.sh -> ../../../../chroots/oci-apply-layers.sh`

**Interfaces:**
- Produces: `oci-apply-layers.sh <rootfs-dir> <layer.tar.gz>...` applies the layers in order. It exits 0 on success and 1 on any error (usage, missing layer, unsafe entry, escape, tar failure). Messages go to stderr with the prefix `[oci] `. It needs only `sh`, `tar`, `readlink -f`, `find` and `rm`, all of which toybox, busybox and GNU provide.

- [ ] **Step 1: Write `chroots/tests/oci-apply-layers-test.sh <helper>`.**
  - Each case builds layers with `tar -czf` from scratch dirs under `mktemp -d`, runs the helper, and prints `PASS <case>` or `FAIL <case>: <why>`.
  - Cases that need GNU tar print `SKIP <case> (needs GNU tar)` when `tar --version` doesn't say GNU.
  - The last line is `ALL OK` only if nothing failed; exit 1 otherwise.

| Case | Layers | Expect |
|---|---|---|
| `file_whiteout` | L1 `etc/a`, `etc/b`; L2 `etc/.wh.a` | exit 0; `etc/a` gone, `etc/b` kept, no `etc/.wh.a` |
| `dir_whiteout` | L1 `var/cache/x/1`; L2 `var/cache/.wh.x` | `var/cache/x` gone |
| `opaque_dir` | L1 `opt/old`; L2 `opt/.wh..wh..opq` + `opt/new` | `opt/old` gone, `opt/new` kept, no marker left |
| `order` | L1 `f`=`1`; L2 `f`=`2` | `f` contains `2` |
| `symlink_escape` | L1 `link -> $T/victim` (absolute); L2 `link/.wh.secret` | exit ≠0; `$T/victim/secret` still exists |
| `missing_layer` | second argument doesn't exist | exit ≠0 |
| `dotdot_entry` (GNU) | `tar -czPf` with member `../escape` | exit ≠0; `$T/escape` not created |
| `absolute_entry` (GNU) | `tar -czPf` with an absolute member `$T/abs/file` | exit ≠0; the rootfs is unchanged |

- [ ] **Step 2: Run it before the helper exists.**
  Run (WSL): `sh chroots/tests/oci-apply-layers-test.sh chroots/oci-apply-layers.sh`
  Expected: `FAIL` lines, no `ALL OK`, exit 1.

- [ ] **Step 3: Implement `chroots/oci-apply-layers.sh`** with `#!/system/bin/sh`, `# SPDX-License-Identifier: GPL-3.0-only`, and a usage comment. Rules:
  - Set `root=$(readlink -f "$1")`; it must be an existing directory. Each layer argument must be a regular file.
  - Per layer, read `tar -tzf` once. A listing failure means exit 1.
  - **Safety pass (all entries, before anything changes):** strip one leading `./` and one trailing `/`. Refuse the layer if any entry starts with `/`, is `..`, starts with `../`, contains `/../`, or ends with `/..`.
  - **Whiteout pass:** for an entry whose basename starts with `.wh.`, let `d` be its directory (empty for top-level).
    - If `$root/$d` exists (or is a symlink), `readlink -f "$root/$d"` must equal `$root` or start with `$root/`. Otherwise exit 1 before deleting anything.
    - Basename `.wh..wh..opq`: remove everything directly inside `$root/$d`, using `find "$root/$d" -mindepth 1 -maxdepth 1 -exec rm -rf {} +`.
    - Otherwise: `rm -rf "$root/$d/<name without .wh.>"`.
    - If `$root/$d` doesn't exist, the whiteout is a no-op.
  - Then `tar -xzpf "$layer" -C "$root"`. A failure means exit 1.
  - Then `rm -f` every whiteout entry's path under `$root`.
  - Read lines with `IFS= read -r`. If the loop runs in a pipe, check the pipe's exit status so a failure inside the loop isn't lost.

- [ ] **Step 4: Run the test in WSL with GNU tools and busybox.**
  Run: `sh chroots/tests/oci-apply-layers-test.sh chroots/oci-apply-layers.sh`
  Then: `BB=$(command -v busybox); B=$(mktemp -d); "$BB" --install -s "$B"; PATH="$B" "$BB" sh chroots/tests/oci-apply-layers-test.sh "$PWD/chroots/oci-apply-layers.sh"`.
  Expected: `ALL OK` both times; GNU-only cases `PASS` in the first run.

- [ ] **Step 5: Run the test on the phone with toybox, as the shell user.**
  Run (Git Bash): `adb shell mkdir -p /data/local/tmp/parrotfix && adb push chroots/oci-apply-layers.sh chroots/tests/oci-apply-layers-test.sh /data/local/tmp/parrotfix/ && adb shell 'cd /data/local/tmp/parrotfix && sh oci-apply-layers-test.sh ./oci-apply-layers.sh'`
  Expected: `ALL OK` (the GNU-only cases may `SKIP`).

- [ ] **Step 6: Wire up shipping and check it.** Edit `Android.bp` and create the asset symlink in WSL.
  Run (WSL): `readlink apps/RyuHeart/assets/scripts/oci-apply-layers.sh && test -r apps/RyuHeart/assets/scripts/oci-apply-layers.sh && grep -c frogger_oci_apply_layers chroots/Android.bp`
  Expected: `../../../../chroots/oci-apply-layers.sh`, then `2`.

### Task 2: `parrot-create.sh` layer-directory input

**Files:**
- Modify: `chroots/parrot-create.sh`. Change the usage comment, the argument check at lines 18–29 and the extract `case` at lines 50–58.

**Interfaces:**
- Consumes: Task 1's `oci-apply-layers.sh`, found as `"${SELF%/*}/oci-apply-layers.sh"`.
- Produces: `parrot-create.sh <dir> [size]`. `<dir>` holds a `layers` file with one `<64 lowercase hex>.tar.gz` name per line, in order, plus those files.
  - The literal string `oci-apply-layers.sh` appears in the script. Task 4 greps for it as the "supports layer dirs" marker.
  - The tarball form and the `-` form are unchanged.

- [ ] **Step 1: Implement the directory branch.**
  - When `[ -d "$1" ]`:
    - Require `$1/layers` to be non-empty.
    - Every non-empty line must be 64 lowercase hex digits followed by `.tar.gz`.
    - Each named file must exist, and its `sha256sum` must equal its hex name.
  - Error texts (via `ba_die`):
    - `no layers file in $DIR`
    - `bad layer name in $DIR/layers: $f`
    - `missing layer $DIR/$f`
    - `sha256 mismatch for layer $f`
  - Collect the full paths with `set --`, so the names pass intact.
  - Extraction: `sh "${SELF%/*}/oci-apply-layers.sh" "$BA_MNT" "$@" && ok=1`. The existing failure cleanup (umount, detach, rm image) applies unchanged.
  - Update the usage line and header comment to show the dir form.

- [ ] **Step 2: Stage a real test input on the phone.** Run this in Git Bash, and keep `$W`: Task 7 Step 4 reuses layer 1.

```bash
export MSYS_NO_PATHCONV=1; W=$(mktemp -d); mkdir "$W/oci"
T=$(curl -fsS "https://auth.docker.io/token?service=registry.docker.io&scope=repository:parrotsec/core:pull" | python -I -c "import sys,json;print(json.load(sys.stdin)['token'])")
for h in 4a63d5085b05963d6a329a1aba292f71abb5480c8c7d3e7b2563626aec906c70 891080a2ab04955b4f9d1850e52a9dd36a73a580d55dc5c8911cb6cc2176a6b0; do
  curl -fsSL -H "Authorization: Bearer $T" -o "$W/oci/$h.tar.gz" "https://registry-1.docker.io/v2/parrotsec/core/blobs/sha256:$h"
  echo "$h.tar.gz" >> "$W/oci/layers"
done
(cd "$W/oci" && sha256sum *.tar.gz)   # each hash must equal its file name
adb push "$W/oci" /data/local/tmp/parrotfix/ && adb push chroots/*.sh /data/local/tmp/parrotfix/
```

- [ ] **Step 3: Create a throwaway image as root.**
  Run: `adb shell su -c "'BA_IMG=/data/local/chroots/parrot-t2.img BA_MNT=/data/local/chroots/parrot-t2 sh /data/local/tmp/parrotfix/parrot-create.sh /data/local/tmp/parrotfix/oci 2G'"`
  Expected: it ends with `done: /data/local/chroots/parrot-t2.img`.
  Then, as root, with `E='CHROOT=parrot BA_IMG=/data/local/chroots/parrot-t2.img BA_MNT=/data/local/chroots/parrot-t2'`:
  1. `$E sh /data/local/tmp/parrotfix/ba-mount.sh`
  2. `ls /data/local/chroots/parrot-t2/var/cache/apt/archives/*.deb` must find nothing (layer 2 applied), and `/data/local/chroots/parrot-t2/usr/bin/apt` must exist.
  3. `$E sh /data/local/tmp/parrotfix/ba-umount.sh`
  4. `rm /data/local/chroots/parrot-t2.img` (this plan created it).

- [ ] **Step 4: Run with a corrupted layer.** Append one byte to the pushed layer-2 copy and rerun Step 3's create command.
  Expected: `sha256 mismatch for layer 891080a2….tar.gz`, non-zero exit, and no `/data/local/chroots/parrot-t2.img` left behind.

### Task 3: `OciPull` registry client

**Files:**
- Create: `apps/RyuHeart/src/org/froggerpro/ryuheart/OciPull.kt`
- Modify: `apps/RyuHeart/src/org/froggerpro/ryuheart/StandaloneBootstrap.kt`. Change `downloadUrl` (lines 354+) and `downloadPublic` (338–339), and add the top-level `HttpStatusException`.
- Modify: `apps/RyuHeart/proguard.flags`. Add `-keep class org.froggerpro.ryuheart.OciPull { *; }`, `-keep class org.froggerpro.ryuheart.OciPull$* { *; }` and `-keep class org.froggerpro.ryuheart.HttpStatusException { *; }`.
- Modify: `../../../frogger-build/fetch-parrot-rootfs.sh:11`. Add the comment `# Keep in sync with OciPull.PARROT_MANIFEST_DIGEST in RyuHeart.`
- Test: `apps/RyuHeart/tests/src/org/froggerpro/ryuheart/OciPullTest.kt`

**Interfaces:**
- Produces (in `StandaloneBootstrap.kt`): `class HttpStatusException(val code: Int, url: String) : IllegalStateException("HTTP $code fetching ${url.substringBefore('?')}")`. `downloadUrl` throws it for non-2xx responses.
- Produces: `StandaloneBootstrap.downloadPublic(urlStr: String, dest: File, onBytes: ((Long, Long) -> Unit)? = null, headers: Map<String, String> = emptyMap())`. Each hop sets `OciPull.headersForHop(initialHost, URL(currentUrl), headers)`.
- Produces in `object OciPull`:
  - `const val PARROT_REPO`, `PARROT_MANIFEST_DIGEST` (with a "keep in sync with `frogger-build/fetch-parrot-rootfs.sh` `PARROT_DIGEST`" comment), `REGISTRY_HOST`, `MANIFEST_ACCEPT`; `val GZIP_LAYER_TYPES: Set<String>`.
  - `data class Layer(val digest: String, val size: Long)` with `val hex` (the digest without `sha256:`) and `val fileName` (`"$hex.tar.gz"`).
  - `class PullException(message: String) : IllegalStateException(message)`.
  - `fun sha256Hex(bytes: ByteArray): String`.
  - `fun parseManifest(body: ByteArray, pin: String): List<Layer>`: throws `PullException` on a pin mismatch, an index, an unknown layer type, a digest not matching `^sha256:[0-9a-f]{64}$`, size ≤ 0, or no layers.
  - `fun layersFileText(layers: List<Layer>): String`: each `fileName` followed by `\n`.
  - `fun headersForHop(originalHost: String, url: URL, headers: Map<String, String>): Map<String, String>`: returns `headers` when `url.host` equals `originalHost` (ignoring case), otherwise `emptyMap()`.
  - `fun messageFor(code: Int): String`: 429 and 404 give the global copy; anything else gives `"Docker Hub returned HTTP $code."`.
  - `fun <T> retryOn401(refreshToken: () -> Unit, block: () -> T): T`.
  - `fun pullLayers(repo: String, pin: String, destDir: File, label: String, onProgress: (String) -> Unit): List<File>`. It blocks, so call it on `Dispatchers.IO`. It returns the layer files in order, writes `destDir/layers`, and throws `PullException`.

- [ ] **Step 1: Write the failing tests in `OciPullTest.kt`.**

```kotlin
@RunWith(AndroidJUnit4::class)
class OciPullTest {
    private val pinned = PARROT_MANIFEST_JSON.toByteArray(Charsets.UTF_8)
    private val pin = OciPull.PARROT_MANIFEST_DIGEST
    private fun pinOf(b: ByteArray) = "sha256:" + OciPull.sha256Hex(b)
    private fun manifest(layerType: String, digest: String) = """{"schemaVersion":2,"mediaType":"application/vnd.oci.image.manifest.v1+json","config":{"mediaType":"application/vnd.oci.image.config.v1+json","digest":"sha256:${"a".repeat(64)}","size":1},"layers":[{"mediaType":"$layerType","digest":"$digest","size":5}]}""".toByteArray()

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
        var calls = 0; var refreshed = 0
        val r = OciPull.retryOn401({ refreshed++ }) { calls++; if (calls == 1) throw HttpStatusException(401, "u"); "ok" }
        assertEquals("ok", r); assertEquals(1, refreshed); assertEquals(2, calls)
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
```

The fixture is a top-level `private const val PARROT_MANIFEST_JSON` in the same file. It is the exact pinned manifest: 672 bytes, LF line endings, no trailing newline, written flush-left inside `"""…"""` with no `trimIndent()`. `fixtureHashesToPin` checks that the copy is exact:

```
{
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
}
```

- [ ] **Step 2: Build; expect it to fail.** Run `m RyuHeart RyuHeartTests`. Expected: test compilation fails with unresolved `OciPull` and `HttpStatusException`.

- [ ] **Step 3: Implement `OciPull` and the `downloadUrl` changes** to the Interfaces above.
  - **Reject an index** if `mediaType` is `application/vnd.oci.image.index.v1+json` or `application/vnd.docker.distribution.manifest.list.v2+json`, or the JSON has a `manifests` key.
  - **`pullLayers` steps:**
    1. Run `destDir.deleteRecursively()`, then `mkdirs()`.
    2. Get the token from the token URL. Use JSON `token`, or `access_token` if that's missing; if both are empty, throw `PullException("Docker Hub gave no token")`.
    3. Download the manifest to `destDir/manifest.json` with `Authorization: Bearer <token>` and `Accept`, then read and delete it.
    4. `parseManifest`.
    5. For each layer `i` of `n`, download the blob to `File(destDir, fileName)`, showing progress via `formatProgress("$label ${i + 1}/$n", got, total)`. If the size or sha256 differs from the manifest, delete the file and throw `PullException("SHA-256 mismatch for Parrot layer ${i + 1} of $n")` (use "Size mismatch…" for a size difference).
    6. Write `destDir/layers`.
  - Wrap every request in `retryOn401({ token = fetchToken() }) { … }`.
  - Map any `HttpStatusException` that escapes to `PullException(messageFor(code))`.
  - Blob URL: `https://registry-1.docker.io/v2/$repo/blobs/$digest`. Manifest URL: `…/manifests/$pin`.

- [ ] **Step 4: Build and run; expect a pass.** Install both APKs and run class `org.froggerpro.ryuheart.OciPullTest`. Expected: `OK (11 tests)`.

### Task 4: One-tap Parrot with root (`StandaloneBootstrap`)

**Files:**
- Modify: `apps/RyuHeart/src/org/froggerpro/ryuheart/StandaloneBootstrap.kt`:
  - `CHROOT_ASSETS` (lines 18–29): make it a public `val` and add `"parrot-create.sh"` and `"oci-apply-layers.sh"`.
  - `ensureScriptsInstalled` ROM check (lines 57–61): add `[ -f /system_ext/bin/oci-apply-layers.sh ] && `.
  - `downloadAndPrepareCmd` (line 115): route `PARROT` to `downloadParrotAndPrepareCmd`.
  - Add the new functions below.
- Modify: `apps/RyuHeart/proguard.flags`. Add `-keep class org.froggerpro.ryuheart.StandaloneBootstrap { public *; }`.
- Test: `apps/RyuHeart/tests/src/org/froggerpro/ryuheart/ParrotBootstrapTest.kt` (new)

**Interfaces:**
- Consumes: Task 3 `OciPull.pullLayers(...)`, `OciPull.PARROT_REPO`, `OciPull.PARROT_MANIFEST_DIGEST`. Task 2's layer-dir form and its marker `oci-apply-layers.sh`.
- Produces in `object StandaloneBootstrap`:
  - `const val PARROT_OCI_DIR = "/data/local/chroots/parrot-oci"`
  - `const val PARROT_CREATE_MARKER = "oci-apply-layers.sh"`
  - `fun parrotCreateCmd(createScript: String, dir: String): String`
  - `fun chooseParrotCreate(romPath: String, romHasMarker: Boolean, localHasMarker: Boolean): String?`. It returns `romPath` if that has the marker, otherwise `"/data/local/chroots/parrot-create.sh"` if that has the marker, otherwise `null`.
  - `suspend fun downloadParrotAndPrepareCmd(ctx: Context, dir: String, onProgress: (String) -> Unit): Result<String>`

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun parrotCreateCmdRemovesStagingEvenOnFailure() {
    val cmd = StandaloneBootstrap.parrotCreateCmd("/system_ext/bin/parrot-create.sh", "/system_ext/bin")
    assertTrue(cmd, cmd.startsWith("sh '/system_ext/bin/parrot-create.sh' '/data/local/chroots/parrot-oci' 32G; rc=\$?; rm -rf '/data/local/chroots/parrot-oci'; [ \$rc -eq 0 ] && "))
    assertTrue(cmd.contains("CHROOT=parrot sh /system_ext/bin/ba-enter.sh /bin/bash -lc "))
    assertTrue(cmd.contains("apt-get install -y --no-install-recommends curl git nmap tcpdump netcat-openbsd python3 ca-certificates openbox xterm fonts-dejavu-core xkb-data"))
}
@Test fun chooseParrotCreatePicksAScriptWithLayerSupport() {
    val rom = "/system_ext/bin/parrot-create.sh"
    assertEquals(rom, StandaloneBootstrap.chooseParrotCreate(rom, romHasMarker = true, localHasMarker = true))
    assertEquals("/data/local/chroots/parrot-create.sh", StandaloneBootstrap.chooseParrotCreate(rom, romHasMarker = false, localHasMarker = true))
    assertNull(StandaloneBootstrap.chooseParrotCreate(rom, romHasMarker = false, localHasMarker = false))
}
@Test fun standaloneInstallsParrotScripts() {
    assertTrue("parrot-create.sh" in StandaloneBootstrap.CHROOT_ASSETS)
    assertTrue("oci-apply-layers.sh" in StandaloneBootstrap.CHROOT_ASSETS)
}
```

- [ ] **Step 2: Build; expect it to fail** with unresolved references.

- [ ] **Step 3: Implement.**
  - **`parrotCreateCmd`:** the prefix the test pins. The `-lc` payload, quoted with `Root.q`, is:
    `export DEBIAN_FRONTEND=noninteractive; apt-get update && apt-get install -y --no-install-recommends curl git nmap tcpdump netcat-openbsd python3 ca-certificates openbox xterm fonts-dejavu-core xkb-data && echo && echo 'Parrot core (32G sparse, with GUI display support) ready!' && exec /bin/bash -l`
  - **`downloadParrotAndPrepareCmd`:**
    1. Resolve the script first, so nothing downloads if it would fail: `scriptPath(dir, "parrot-create.sh")`; check the marker in it and in `/data/local/chroots/parrot-create.sh` with `grep -qs`; call `chooseParrotCreate`.
    2. If that gives `null`, fail with "parrot-create.sh on this device is too old for one-tap Parrot. Reopen RyuHeart with root so it can install its own copy."
    3. Pull into `File(ctx.cacheDir, "parrot-oci")` with the label `"Downloading Parrot core"`.
    4. Move the dir as root to `PARROT_OCI_DIR`: `rm -rf` the target, then `mv`, falling back to `cp -r` then `rm -rf`, then `chmod -R go-rwx`.
    5. Return `parrotCreateCmd(script, dir)`.
    6. On any failure, delete the cache dir.

- [ ] **Step 4: Build and run; expect a pass.** Run class `org.froggerpro.ryuheart.ParrotBootstrapTest`. Expected: `OK (3 tests)`.

### Task 5: One-tap Parrot without root (`ProotRuntime`)

**Files:**
- Modify: `apps/RyuHeart/src/org/froggerpro/ryuheart/Chroots.kt`. In `enum class Chroot`, add `val usesApt get() = this == KALI || this == PARROT`.
- Modify: `apps/RyuHeart/src/org/froggerpro/ryuheart/ProotRuntime.kt`:
  - `isInstalled` line 40: PARROT checks `usr/bin/apt`, like Kali.
  - `prepareRootfs` line 100: `if (c.usesApt)` instead of `if (c == Chroot.KALI)`.
  - Line 282: a real PARROT branch.
  - Add `parrotExtractCmd` and a helper that installs the script from assets.
- Modify: `apps/RyuHeart/proguard.flags`. Add `-keep class org.froggerpro.ryuheart.ProotRuntime { public *; }`.
- Test: `apps/RyuHeart/tests/src/org/froggerpro/ryuheart/ParrotBootstrapTest.kt` (add) and `ParrotChrootTest.kt` (add).

**Interfaces:**
- Consumes: Task 3 `OciPull.pullLayers`; Task 1's helper from `assets/scripts/oci-apply-layers.sh`.
- Produces:
  - `Chroot.usesApt: Boolean`
  - `ProotRuntime.parrotExtractCmd(helper: String, ociDir: File, layerFiles: List<File>, dstDir: File): String`. It returns one `( … )` subshell: build `<dst>.partial`, apply the layers in order, delete `ociDir` whatever happened, and rename to `<dst>` only if the helper succeeded and `<dst>.partial/usr/bin/apt` is executable.

- [ ] **Step 1: Write the failing tests.**

```kotlin
// ParrotChrootTest
@Test fun aptChrootsAreKaliAndParrot() {
    assertTrue(Chroot.KALI.usesApt); assertTrue(Chroot.PARROT.usesApt)
    assertFalse(Chroot.BLACKARCH.usesApt); assertFalse(Chroot.ALPINE.usesApt)
}
// ParrotBootstrapTest
@Test fun parrotExtractCmdRenamesOnlyAfterApt() {
    val cmd = ProotRuntime.parrotExtractCmd("/h/oci-apply-layers.sh", File("/c/parrot-oci"),
        listOf(File("/c/parrot-oci/a.tar.gz"), File("/c/parrot-oci/b.tar.gz")), File("/f/proot/parrot"))
    assertTrue(cmd.startsWith("(") && cmd.endsWith(")"))
    assertTrue(cmd.contains("sh '/h/oci-apply-layers.sh' '/f/proot/parrot.partial' '/c/parrot-oci/a.tar.gz' '/c/parrot-oci/b.tar.gz'"))
    assertTrue(cmd.indexOf("rm -rf '/c/parrot-oci'") < cmd.indexOf("[ -x '/f/proot/parrot.partial/usr/bin/apt' ]"))
    assertTrue(cmd.removeSuffix(")").trimEnd().endsWith("mv '/f/proot/parrot.partial' '/f/proot/parrot'"))
}
```

- [ ] **Step 2: Build; expect it to fail** with unresolved `usesApt` and `parrotExtractCmd`.

- [ ] **Step 3: Implement.**
  - **PARROT branch:**
    1. Pull into `File(stageDir, "parrot-oci")` with the label `"Downloading Parrot core (rootless)"`.
    2. Copy `assets/scripts/oci-apply-layers.sh` to `filesDir/scripts/oci-apply-layers.sh`.
    3. `extractCmd = parrotExtractCmd(...)`.
    4. `postInit` = Kali's rootless `postInit` with the last echo changed to `Rootless Parrot PRoot ready!`. Factor it into a private `aptPostInit(readyText: String)` that both branches use.
    5. `tarFile` may stay unassigned in this branch; it isn't read after the `when`.
  - **`parrotExtractCmd`:** `( rm -rf <dst> <dst>.partial && mkdir -p <dst>.partial && echo '[rootless] Applying Parrot image layers…' && sh <helper> <dst>.partial <layers…>; rc=$?; rm -rf <ociDir>; [ $rc -eq 0 ] && [ -x <dst>.partial/usr/bin/apt ] && mv <dst>.partial <dst> )`. Quote every path with `Root.q`.

- [ ] **Step 4: Build and run; expect a pass.** Run classes `ParrotBootstrapTest` and `ParrotChrootTest`. Expected: `OK` for both. `ParrotChrootTest` still contains `onlyParrotIsRootOnly` until Task 6.

### Task 6: Remove the root-only gate; Parrot card UI

**Files:**
- Modify: `apps/RyuHeart/src/org/froggerpro/ryuheart/Chroots.kt:23-24`. Delete `rootOnly` and its KDoc.
- Modify: `MainActivity.kt:276` and `Recon.kt:286`. Delete the `if (!… && c.rootOnly) continue` lines.
- Modify: `SecurityModes.kt:279`. Use `count { model.status[it]?.exists == true }`.
- Modify: `Everything.kt:43-48`. The signature becomes `fun gate(status: ChrootStatus?): Int?`, without the root line. Update the caller at `Everything.kt:55`.
- Modify: `res/values/strings.xml:279`. Replace `parrot_needs_root` with `<string name="parrot_tor_needs_root">Tor privacy (AnonSurf) needs root.</string>`.
- Modify: `Screens.kt`:
  - line 201: the root description copy;
  - line 208: the rootless description copy;
  - lines 236–251: drop the PARROT special case, so Parrot goes through the generic Bootstrap branch with the label "Bootstrap Parrot (190 MB)";
  - after line 332: when `c == Chroot.PARROT && s?.exists == true && model.rootOk.value != true`, show `Text(stringResource(R.string.parrot_tor_needs_root), style = MaterialTheme.typography.bodySmall)`.
- Test: `EverythingTest.kt` and `ParrotChrootTest.kt`.

**Interfaces:**
- Produces: `Everything.gate(status: ChrootStatus?): Int?`. `Chroot.rootOnly` no longer exists.

- [ ] **Step 1: Update the tests.**
  - In `EverythingTest`, replace `gateBlocksParrotWithoutRoot` with:

    ```kotlin
    @Test fun gateIsTheSameForEveryChroot() {
        assertNull(Everything.gate(ChrootStatus(exists = true, mounted = true)))
        assertEquals(R.string.everything_need_create, Everything.gate(null))
        assertEquals(R.string.everything_need_create, Everything.gate(ChrootStatus(exists = false)))
        assertEquals(R.string.everything_need_mount, Everything.gate(ChrootStatus(exists = true, mounted = false)))
    }
    ```

  - Delete `gateRequiresCreateThenMount` and `gateAllowsWhenMounted`; the new test covers them.
  - In `ParrotChrootTest`, delete `onlyParrotIsRootOnly`.

- [ ] **Step 2: Build; expect it to fail.** The `gate` calls no longer match the old signature.

- [ ] **Step 3: Implement the file changes listed above.**
  Run (WSL): `grep -rn "rootOnly\|parrot_needs_root" apps/RyuHeart`
  Expected: no output.

- [ ] **Step 4: Build and run; expect a pass.** Run classes `EverythingTest`, `ParrotChrootTest` and `StringResourcesTest`. Expected: `OK` for each.

### Task 7: End to end on the phone

**Files:** none. If Step 4's hardlink check fails, modify `ProotRuntime.kt` as that step says.

- [ ] **Step 0: Rooted, standalone APK.**
  - Build it with `frogger-build/build-standalone-ryuheart.sh` (WSL, under `mem-limit.sh`, with no other build running), then `adb install -r` `out/standalone/RyuHeart-v0.1-arm64.apk`.
  - The user grants it root in KernelSU when asked.
  - Tap Bootstrap Parrot and check the same things as Step 1.
  - Then unmount Parrot from the card and remove the `/data/local/chroots/parrot.img` this step created, so Step 1 starts clean.

- [ ] **Step 1: Rooted, ROM app** (the update installed with `adb install -r`).
  - On the Chroots tab, the Parrot card shows "Bootstrap Parrot (190 MB)" and the root description. Check with a UI dump: `adb shell uiautomator dump /sdcard/u.xml && adb shell cat /sdcard/u.xml`.
  - Tap it. The terminal must end at `Parrot core (32G sparse, with GUI display support) ready!` and a shell.
  - Note which `parrot-create.sh` ran (`/system_ext/bin` or `/data/local/chroots`).
  - Then:
    - `adb shell su -c "'ls /data/local/chroots/parrot-oci'"` must fail (the dir is gone).
    - In the Parrot shell, `ls /var/cache/apt/archives/*.deb` must find nothing and `apt-get update` must succeed.
    - The Tor privacy card must be visible.

- [ ] **Step 2: Rootless.**
  - Use the standalone APK from Step 0. Ask the user to remove its KernelSU root grant; that is their setting to change. Then force-stop it and reopen it.
  - The Parrot card shows the rootless description and the Bootstrap button. Tap it.
  - The terminal ends at `Rootless Parrot PRoot ready!`. Inside, `apt-get update` works.
  - `run-as` is unavailable on a release APK, so check from the card: Disk shows a size, Packages shows a count.
  - The note "Tor privacy (AnonSurf) needs root." is shown, and Parrot appears in the Run-in chips.

- [ ] **Step 3: Failure cleanup (only with the user's OK, because it toggles Wi-Fi).**
  - Start a rooted bootstrap, then run `adb shell su -c "'svc wifi disable; svc data disable'"` during the 187 MB download.
  - Expected: an error message, no `/data/local/chroots/parrot-oci`, no new `parrot.img`, and the card still offers Bootstrap.
  - Re-enable Wi-Fi and data afterwards.

- [ ] **Step 4: Hardlinks under rootless extraction.**
  - In WSL, run `tar -tvzf <layer1> | grep ' link to ' | head -20` on layer 1 from Task 2 Step 2.
  - In the rootless Parrot shell, check that each listed path exists and `perl -e 'print "ok\n"'` prints `ok`.
  - **If any are missing:**
    - Change `parrotExtractCmd`'s helper call to run under PRoot with the host's root, using the same env as `enterCmd`: `LD_LIBRARY_PATH`, `PROOT_TMP_DIR`, `PROOT_LOADER` and `PROOT_NO_SECCOMP=1`, plus the `/system/bin/sh -c 'exec "$@"' _` hand-off. The call becomes `<libkaeru_proot.so> --link2symlink -0 /system/bin/sh <helper> <partial> <layers…>`, with no `-r`.
    - Update `parrotExtractCmdRenamesOnlyAfterApt` to expect the `--link2symlink` prefix.
    - Rebuild, then rerun Steps 2 and 4.
    - Tell the user that rootless Kali extracts the same way and probably has the same gap.
