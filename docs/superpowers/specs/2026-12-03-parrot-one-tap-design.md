# Parrot one-tap setup: rooted and rootless, no PC

Date: 2026-12-03 · Status: draft for approval

This supersedes one non-goal of `2026-11-30-parrot-everything-design.md`: "Parrot under PRoot /
the standalone APK (root-only, like Kali and BlackArch)". Kali and BlackArch have since gained
rootless PRoot bootstraps; Parrot is now the odd one out.

## Intent

Today Parrot is the only chroot that needs a PC. You run `frogger-build/fetch-parrot-rootfs.sh`
(skopeo + umoci, or podman), `adb push` the tarball, then type `parrot-create.sh` in a root
terminal. Standalone-APK users and anyone without root cannot get Parrot at all.

The user wants "an easier way" that also covers "standalone users too" and "all should be
accessible". In practice: Parrot gets the same one-tap Bootstrap button as Kali, in the ROM app
and the standalone APK, with or without root.

## Goals

- One tap ("Bootstrap Parrot (190 MB)") on the Parrot card, for every user:
  - with root: a loop-image chroot in `/data/local/chroots`, like Kali;
  - without root: a PRoot rootfs in app storage, like rootless Kali.
- No PC, Docker, skopeo or umoci. The app pulls the image straight from Docker Hub.
- The same verified content as the PC path, through a chain from a digest pinned in the APK:
  pinned manifest digest → manifest bytes → layer digests → layer bytes.
- Without root, Parrot shows up wherever the other chroots do: Run-in chips, the Recon audit,
  the Everything button, and the rootless installed count.
- The PC path keeps working: `fetch-parrot-rootfs.sh --push` plus `parrot-create.sh <tarball>`.

## Non-goals

- Following `:latest`, or updating the pin over the network. Bumping the image is a code change.
- The Tor/AnonSurf privacy card without root. It needs iptables and `kaeru-mode`, so it stays
  root-only.
- Resumable downloads. Kali and BlackArch don't resume either; a failed download means tapping
  again.
- Docker Hub accounts or user-supplied tokens.
- `ShizukuBridge.bootstrapProotChroot`. It has no callers, so leave it, including its Parrot
  failure branch.
- Pulling other OCI images from the UI.

## Anti-goals (a failure even if it "works")

- Unverified bytes reaching a rootfs. Any digest or size mismatch stops the install, deletes the
  file and says which layer failed.
- A half-extracted rootless Parrot that the card reports as installed.
- A whiteout entry deleting anything outside the rootfs being built.
- The Docker Hub token going to any host except `registry-1.docker.io`, or being logged or
  written to disk.

## Constraints (checked on 2026-12-03)

- **Pinned image:** `parrotsec/core`, arm64 image manifest
  `sha256:f5f466de9e670eb65ca645b9c33d8340b64fac9abce801884834395819c0ef76`. This is the same pin
  as `PARROT_DIGEST` in `fetch-parrot-rootfs.sh`. I fetched it from Docker Hub, and its sha256
  equals the pin.
  - It is an OCI image manifest (not an index).
  - Config: `sha256:968cdd40…2b22` (architecture arm64, Cmd `/bin/bash`).
  - Layer 1: `sha256:4a63d508…6c70`, 186,958,553 bytes, `tar+gzip`, from `COPY /parrot/ /`. This
    is the rootfs.
  - Layer 2: `sha256:891080a2…b6a0`, 4,615 bytes, `tar+gzip`. It holds only OCI whiteouts that
    delete the apt `.deb` cache and the package lists layer 1 left behind, plus empty `lock`
    files and directories. It has no opaque-directory markers.
- `:latest` has moved on (arm64 is now `sha256:c2b2ab36…`), but the pinned digest is still
  served. If Docker Hub ever drops it, the manifest request returns 404, and fixing that means
  bumping the pin.
- **Registry flow** (tested from the PC):
  1. Get an anonymous token from `https://auth.docker.io/token?service=registry.docker.io&scope=repository:parrotsec/core:pull`.
  2. Get the manifest by digest from `https://registry-1.docker.io/v2/parrotsec/core/manifests/<digest>`, with an OCI `Accept` header.
  3. Get each blob from `/v2/parrotsec/core/blobs/<digest>`. Blob requests may redirect to a CDN and support `Range`.
- **Pull limits:** Docker Hub limits anonymous pulls per IP. A manifest GET counts as one pull;
  blob downloads don't. One install is one pull, so this only matters behind a shared or CGNAT IP.
- **Tar:** both paths extract with Android's toybox `tar` (as root in `parrot-create.sh`, as the
  app's own user when rootless). It handles gzip but not zstd.
- **Downloads:** `StandaloneBootstrap.downloadUrl` is HTTPS-only and follows redirects itself (at
  most 6), but it cannot send request headers yet.
- **Script lookup:** `ChrootTools.dir()` and `scriptPath()` prefer `/system_ext/bin`. A
  standalone APK on an older KaeruOS ROM would therefore pick up that ROM's old
  `parrot-create.sh`, which accepts only one tarball.
- **Bundling:** `parrot-create.sh` is already in `apps/RyuHeart/assets/scripts/` (a WSL symlink).
  It is missing from `StandaloneBootstrap.CHROOT_ASSETS`, so the standalone APK never installs it.
- **apt under PRoot** needs `APT::Sandbox::User "root"`. `ProotRuntime.prepareRootfs` sets this
  only for KALI today.
- **Tests** are instrumentation tests (`android_test` RyuHeartTests, run on the device), so
  `org.json` is available to them.
- **Uncommitted work:** `device/nothing/FroggerPro` has uncommitted changes in `Chroots.kt`
  (BlackArch keyring signers) and `BoardConfig.mk` (Wi-Fi `CHIP_NAME`). Build on top of them;
  don't revert or stash them away.

## Approaches

| Approach | Trade-offs | Verdict |
|---|---|---|
| **A. Pull from Docker Hub in the app** | No hosting, and the content comes straight from Parrot's official image, with the same pin as the PC path. Costs a small registry client and whiteout handling. | **Chosen by the user** |
| B. Host our own flattened tarball (built by `fetch-parrot-rootfs.sh`) with a pinned sha256 | The app code would match Kali's exactly. But we'd have to host and redistribute it, and re-upload by hand on every bump. | Not chosen |
| C. Keep the PC path, with friendlier instructions | Fails "standalone too" and "no PC". | Rejected |

## Design

### 1. Registry client (new Kotlin file, e.g. `OciPull.kt`)

- Constants:
  - `PARROT_REPO = "parrotsec/core"`
  - `PARROT_MANIFEST_DIGEST = "sha256:f5f466de…ef76"`, with a comment saying to keep it in sync
    with `PARROT_DIGEST` in `frogger-build/fetch-parrot-rootfs.sh`. Add the matching comment there.
- Flow:
  1. Get the token.
  2. GET the manifest by digest, with `Accept: application/vnd.oci.image.manifest.v1+json,
     application/vnd.docker.distribution.manifest.v2+json`.
  3. The sha256 of the raw body bytes must equal the pin.
  4. Validate the manifest:
     - It is an image manifest, not an index.
     - Every layer's media type is gzip tar: `application/vnd.oci.image.layer.v1.tar+gzip` or
       `application/vnd.docker.image.rootfs.diff.tar.gzip`.
     - Every digest matches `sha256:[0-9a-f]{64}`.
  5. Download each layer to `<hex>.tar.gz` in a staging dir, showing progress as
     "Downloading Parrot core (x / 178 MB · n%)…".
  6. Check each layer's size and sha256 against the manifest.
- Skip the config blob: the pin already fixes the architecture.
- Errors:
  - 401: refetch the token once, then retry.
  - 429: "Docker Hub is rate-limiting this network. Try again later or on another network."
  - 404 on the manifest: "The pinned Parrot image is no longer on Docker Hub; RyuHeart needs an update."
  - A mismatch deletes the file and names the layer.
- `downloadUrl` gains an optional headers map:
  - Send `Authorization` only to `registry-1.docker.io`.
  - Drop it when a redirect goes to another host (the CDN URL is pre-signed).
- Keep the manifest validation and digest checks as pure functions, so tests can feed them
  the real manifest bytes.
- Both the rooted and the rootless paths use this client.

### 2. Layer helper (new `chroots/oci-apply-layers.sh`)

- Usage: `oci-apply-layers.sh <rootfs-dir> <layer.tar.gz>...`. It applies the layers in order.
- For each layer:
  1. List the entries (`tar -tzf`). Refuse the whole layer if any entry is absolute or has a `..`
     component.
  2. For `<dir>/.wh..wh..opq`: empty `<dir>`, removing what the earlier layers put there.
  3. For `<dir>/.wh.<name>`: run `rm -rf <dir>/<name>`.
  4. Extract the layer with `tar -xzpf`.
  5. Delete the marker files this layer just wrote.
- POSIX `sh`. It must run under Android toybox (both as root and as the app's user) and under GNU
  tools (for WSL tests).
- Applies any image's whiteouts, not just layer 2's, so the next digest bump needs no script
  changes.
- Ship it like the other chroot scripts:
  - a `chroots/Android.bp` entry, installed into `/system_ext/bin`;
  - an `assets/scripts/` symlink, created in WSL, not Windows;
  - an entry in `CHROOT_ASSETS`.

### 3. With root (ROM app and standalone APK)

- **`parrot-create.sh` gets a new input form:** `parrot-create.sh <dir> [size]`.
  - `<dir>` holds a `layers` file, written by the app, that lists the layer file names in order.
    The layer files sit next to it.
  - The script rechecks each file's sha256 against its name (toybox `sha256sum`).
  - It then calls `${SELF%/*}/oci-apply-layers.sh` on the mounted image.
  - The tarball form and the `-` (stdin) form stay as they are, and so does everything after
    extraction (aid_inet groups, resolv.conf, `apt-get update`).
- **`StandaloneBootstrap`:** `downloadAndPrepareCmd` routes PARROT to a new
  `downloadParrotAndPrepareCmd` and no longer fails it. That function:
  1. Pulls the layers into app cache.
  2. Moves them as root into `/data/local/chroots/parrot-oci/`.
  3. Returns `sh <parrot-create.sh> /data/local/chroots/parrot-oci 32G && rm -rf …/parrot-oci &&
     CHROOT=parrot sh $dir/ba-enter.sh /bin/bash -lc '<apt-get update + the same package set as
     Kali, then "Parrot ready" and exec bash -l>'`.
- **Older ROM scripts:** if the resolved `parrot-create.sh` lacks layer-dir support (grep for a
  marker), the app stages the APK's copies of `parrot-create.sh` and `oci-apply-layers.sh` into
  `/data/local/chroots` and uses those. This is the same pattern as `expandCmd`'s `ba-expand.sh`
  hotfix. Since the helper is found next to `parrot-create.sh`, the staged pair works together.
- **Script install:** add `parrot-create.sh` and `oci-apply-layers.sh` to `CHROOT_ASSETS`, and
  add `oci-apply-layers.sh` to the `hasAllRomScripts` check.
- **Image size:** stays at `parrot-create.sh`'s current default, 32G sparse.

### 4. Without root (PRoot, ROM app or standalone APK)

- `ProotRuntime.bootstrapAndPrepareCmd` gets a PARROT branch:
  1. Pull into `cacheDir/proot-dl/parrot-oci/`.
  2. Copy `oci-apply-layers.sh` from assets to `filesDir/scripts/`.
  3. The extract command builds `<dst>.partial`, applies the layers, deletes the layer files,
     checks that `usr/bin/apt` is present, and only then renames it to `<dst>`.
- `isInstalled(PARROT)` checks for `usr/bin/apt`, as Kali's does.
- `prepareRootfs` writes the `APT::Sandbox::User "root"` config for every apt chroot (KALI and
  PARROT), not just KALI.
- `postInit` matches rootless Kali: sandbox config, `apt-get -o APT::Sandbox::User=root update`,
  then the same small package set, then "Rootless Parrot PRoot ready!".

### 5. Gates and UI

- Remove `Chroot.rootOnly` and every use of it:
  - Run-in chips in `MainActivity.kt`
  - the Recon audit (`Recon.kt`)
  - the rootless installed count (`SecurityModes.kt`)
  - `Everything.gate`
- Remove the `parrot_needs_root` string.
- `ParrotPrivacyCard` stays root-only (it is already gated on `rootOk == true` in `Screens.kt`).
  Without root, the Parrot card shows one line: "Tor privacy (AnonSurf) needs root."
- `Screens.kt`:
  - Parrot uses the normal Bootstrap button: "Bootstrap Parrot (190 MB)".
  - Remove the "Create from a terminal…" text.
  - With root, the description reads: "Starts at 32G sparse · official Parrot core arm64 image
    from Docker Hub (~190 MB, pinned digest, SHA-256 verified)."
  - Without root, it reads: "Rootless PRoot · official Parrot core arm64 image (~190 MB, pinned
    digest, SHA-256 verified) · runs with zero root."

### 6. PC path

`fetch-parrot-rootfs.sh` stays as it is and still feeds the tarball form of `parrot-create.sh`.
Bumping the image means changing both pins together.

## Verification

- **Tests (RyuHeartTests):**
  - The real manifest saved as a fixture hashes to the pin.
  - Validation rejects an index manifest, a zstd layer, and a malformed digest.
  - Update the existing Parrot tests:
    - `ParrotChrootTest` no longer asserts `rootOnly`.
    - `EverythingTest` gates Parrot only on created/mounted, like the other chroots.
- **`oci-apply-layers.sh` in WSL, with hand-made layers:**
  - Removes a whited-out file and a whited-out directory.
  - Empties an opaque directory but keeps the same layer's new files in it.
  - Rejects a `..` entry and an absolute entry.
  - Leaves no `.wh.*` files behind.
- **On the phone, three ways:**
  - ROM app with root.
  - Standalone APK with root.
  - Standalone APK without root.

  Each must reach a Parrot shell where `apt-get update` works and `/var/cache/apt/archives/`
  holds no `.deb` files (which shows layer 2 was applied).
- **Rootless hardlinks (open risk):** after the rootless extract, check that hardlinked files
  survived, e.g. that `/usr/bin/perl -v` runs. Android may refuse hardlinks for the app's user.
  If so, run the helper under `libkaeru_proot.so --link2symlink -0` with no `-r`, so the host's
  `/` stays root and PRoot turns each `link()` into a symlink. This is how proot-distro extracts.
  Rootless Kali extracts the same way today, so the result applies there too.

## Left to the builder

- File and function names, and the exact progress and error wording.
- The marker used to detect a `parrot-create.sh` that supports layer dirs.
- Whether a cancelled download leaves its partial file in cache.
- The hardlink fallback, if the check above shows it is needed.

## Calls I made (not discussed with the user)

- Whiteouts are handled generically instead of special-casing the 4.6 KB layer, so a digest bump
  stays a one-line change.
- 32G sparse stays the rooted default (the existing `parrot-create.sh` default).
- A rootless extract builds `<dst>.partial` and renames it on success, so a failed extract never
  looks installed.
- The token is dropped on cross-host redirects; clear messages for 429 and a missing pin.
- One line on the rootless Parrot card explains why the Tor card is missing.
- The dead Shizuku bootstrap path is left alone.
