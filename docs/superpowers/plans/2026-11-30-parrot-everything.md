# Parrot Chroot, AnonSurf/Dark Exclusion and Everything Installs — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add Parrot as a fourth root chroot, an AnonSurf privacy card that can never run alongside Dark mode, and a two-confirm "Everything" install per chroot.

**Architecture:** Parrot reuses the shared chroot scripts through a new `parrot` profile in `chroots/ba-common.sh` plus `parrot-create.sh`; `kaeru-mode` learns the new chroot and an `anonsurf-status` probe that `dark` mode checks. RyuHeart gains `Chroot.PARROT`, a privacy card gated by a pure `PrivacyGate`, and an `Everything` flow (`Pkg.everything`, size estimate, two dialogs). A spike decides whether the card wraps stock AnonSurf or our own Tor routing.

**Tech Stack:** Android shell (toybox/mksh) scripts, Soong `prebuilt_etc`/`sh_binary`, Kotlin + Compose (RyuHeart), AndroidX instrumentation tests, iptables.

**Spec:** `docs/superpowers/specs/2026-11-30-parrot-everything-design.md` (repo `device/nothing/FroggerPro`). Read it before any task.

**Runs after:** `docs/superpowers/plans/2026-11-30-redteam-board.md` is complete (same branch, `ryukaeru-0.1`).

## Global Constraints

- Repo `device/nothing/FroggerPro`, branch `ryukaeru-0.1`; app paths relative to `apps/RyuHeart/`. Commit only the files a task names; if `user.email` is unset use `git -c user.name=dellis495-oss -c user.email=dellis495@gmail.com commit …`; trailer `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Build/test exactly as in the Red Team plan's "Build and test commands" (`breakfast FroggerPro user`, `$ANDROID_PRODUCT_OUT`, `m RyuHeart RyuHeartTests`, install, `am instrument`). One Soong build at a time (`pgrep -af soong_build` empty first; soong can OOM this 31 GB machine).
- Until the next ROM build, test new/changed shell scripts on the phone from `/data/local/tmp/parrotfix/` (push there; run with `su -c 'sh …'`), never by remounting `/system_ext`.
- Parrot: profile id `parrot`, image `/data/local/chroots/parrot.img`, mount `/data/local/chroots/parrot`, rootfs check `/usr/bin/apt`, `BA_KEEP_IMAGE=0`, default size **32G** sparse, root-only, **not** mounted at boot.
- Rootfs: `parrotsec/core` arm64 pinned by digest → `parrot-core-arm64.tar.gz` + `.sha256`; no unpinned pulls.
- Never flush or reorder Android/netd iptables chains. Any rules we add live only in chains named `KAERU_PARROT_*`.
- All user-supplied shell values through `Root.q()`. UI text in `res/values/strings.xml`.
- Dark mode is a kill-switch (`fw_tor_guard on`), not a Tor router; disabled-button text: "Dark mode's kill-switch only lets Tor apps (Orbot, Tor Browser) and VPNs out, so AnonSurf can't run. Leave Dark mode first."
- Everything toast text exactly: "OK, backdooring your system now…"
- Do not reboot/flash the phone or run `kaeru-mode burn`.

## Review Focus

1. **Stopping AnonSurf (or our routing) leaves Android's firewall exactly as before** — `iptables-save` minus `KAERU_PARROT_*`/AnonSurf lines matches the pre-start snapshot, and Wi-Fi/mobile data still work. Test: Task 4 Step 4 diff check.
2. **Everything pressed on a chroot that isn't created or mounted** — button disabled with the reason, no command runs. Test: Task 6 `everythingGateNeedsMountedChroot`.
3. **Size query fails or times out** — dialog shows the per-chroot fallback figure instead of hanging or "0 B". Test: Task 6 `sizeParseFallsBack`.
4. **Parrot chosen without root (PRoot/standalone)** — clear "needs root" message, no PRoot bootstrap attempt, no crash. Test: Task 3 `parrotNeedsRoot`.
5. **`anonsurf-status` can't tell (iptables missing/errors)** — entering Dark proceeds with a warning; RyuHeart refuses Start AnonSurf. Test: Task 5 `unknownStateRefusesStart` and Task 4 Step 5.

---

### Task 1: Parrot rootfs, create script and chroot profile

**Files:**
- Create: `../../../frogger-build/fetch-parrot-rootfs.sh` (i.e. `/var/mnt/frogger/FroggerPro/frogger-build/fetch-parrot-rootfs.sh`)
- Create: `chroots/parrot-create.sh`
- Modify: `chroots/ba-common.sh` (new `parrot)` profile in the `CHROOT` case; update the error text to list parrot)
- Modify: `chroots/Android.bp` (module `frogger_parrot_create` like `frogger_kali_create`, and add it to the `required` list near line 95)
- Modify: `security-modes/kaeru-mode.sh` (add `parrot` to the chroot path map ~297-300, `dark_overlay_umount` all/case ~415-425, loops at ~525/532/542, usage comments 16-23)
- Modify: `apps/RyuHeart/assets/scripts/` — add symlink `parrot-create.sh -> ../../../../chroots/parrot-create.sh`

**Interfaces:**
- Produces: `CHROOT=parrot` works with `ba-mount.sh`, `ba-umount.sh`, `ba-enter.sh`, `ba-expand.sh`; `parrot-create.sh <tarball|-> [size, default 32G]`; `kaeru-mode … parrot` accepted wherever kali/blackarch/alpine are; host script `fetch-parrot-rootfs.sh [--push]` producing `parrot-core-arm64.tar.gz{,.sha256}` in `frogger-build/pending/parrot/` and with `--push` copying both to `/data/local/chroots/`.

- [ ] **Step 1: Write `fetch-parrot-rootfs.sh`.** Pin `PARROT_DIGEST=sha256:<arm64 manifest digest>` at the top (look it up once with `skopeo inspect --raw docker://docker.io/parrotsec/core:latest` and pick the `arm64` entry; record the date). Use skopeo (`copy docker://…@$PARROT_DIGEST oci:…`) + `umoci unpack`/layer flatten, or `podman create --platform linux/arm64` + `podman export`; fail if neither tool exists. Verify the unpacked tree has `usr/bin/apt` and is aarch64 (`file usr/bin/apt`). Write `sha256sum` output to `.sha256`.
- [ ] **Step 2: Run it.** Expected: tarball + sha file exist; `tar tzf … | grep -c usr/bin/apt` → `1`.
- [ ] **Step 3: Write `parrot-create.sh`** by following `kali-create.sh` (sha check from `$TARBALL.sha256`, refuse overwrite/mounted, sparse image, `ba_label_image`, extract, `ba_detach_loops` on failure), default size `32G`, gzip only. After extraction: write `/etc/resolv.conf` like `ba-mount.sh` does, then `CHROOT=parrot sh ba-mount.sh` and run `apt-get update` once inside via `ba-enter.sh`; unmount at the end.
- [ ] **Step 4: Edit `ba-common.sh`, `Android.bp`, `kaeru-mode.sh`, asset symlink.** `sh -n` every changed script → no output.
- [ ] **Step 5: Verify on the phone:** `fetch-parrot-rootfs.sh --push`; push changed scripts to `/data/local/tmp/parrotfix/`; `su -c 'sh /data/local/tmp/parrotfix/parrot-create.sh /data/local/chroots/parrot-core-arm64.tar.gz'` → ends "[parrot] …"; then `CHROOT=parrot sh …/ba-mount.sh` → `ready: /data/local/chroots/parrot`; `CHROOT=parrot sh …/ba-enter.sh -c 'cat /etc/os-release | head -2; apt --version'` → Parrot + apt; `nsenter -t 1 -m -- grep /data/local/chroots/parrot/dev /proc/self/mountinfo` shows `-` (private) not `shared:`; `ls -Z /data/local/chroots/parrot.img` → `frogger_chroot_image_file`; then `ba-umount.sh` → `unmounted` and `/dev/pts` still `devpts`.
- [ ] **Step 6: Commit** the five repo files + symlink (the frogger-build script is in the parent repo: commit it there separately with the same identity rules) — "chroots: Parrot profile and create script".

---

### Task 2: AnonSurf feasibility spike (throwaway)

**Files:**
- Create: `docs/superpowers/notes/2026-11-30-anonsurf-spike.md` (results only; no product code)

- [ ] **Step 1: Snapshot rules.** `su -c 'iptables-save > /data/local/tmp/parrotfix/v4.before; ip6tables-save > /data/local/tmp/parrotfix/v6.before'`.
- [ ] **Step 2: Try stock AnonSurf** in the mounted Parrot chroot: `apt-get install -y anonsurf` (or Parrot's package name), then `anonsurf start`. Record: does it start without systemd; error output.
- [ ] **Step 3: Check the three criteria** from the spec: (1) started, (2) Android networking intact (`ping -c1 1.1.1.1` from host shell with Wi-Fi; netd chains `bw_*`, `fw_*`, `oem_*` still present in `iptables-save`), (3) chroot traffic exits via Tor (`curl -s https://check.torproject.org/api/ip` from inside the chroot → `"IsTor":true`).
- [ ] **Step 4: Restore immediately:** `anonsurf stop` (if it ran), then `iptables-restore < v4.before; ip6tables-restore < v6.before`; confirm `diff <(iptables-save | grep -v '^#') <(grep -v '^#' v4.before)` is empty and Wi-Fi works.
- [ ] **Step 5: Write the note:** criteria results, exact commands, AnonSurf's chain/rule names if it ran, and the verdict line `VERDICT: stock` or `VERDICT: own-routing`. Commit the note — "docs: AnonSurf spike results".

---

### Task 3: `Chroot.PARROT` in RyuHeart

**Files:**
- Modify: `src/org/froggerpro/ryuheart/Chroots.kt` (`enum class Chroot`: add `PARROT("parrot", "Parrot")`; add `val rootOnly get() = this == PARROT`)
- Modify: every exhaustive `when (c)` / per-chroot table that breaks the build or shows chroot-specific text (known: `MainActivity.kt:263`, `Screens.kt:193-233`, `ProotRuntime.kt:32`; build errors list the rest)
- Modify: `res/values/strings.xml`
- Test: `tests/src/org/froggerpro/ryuheart/ParrotChrootTest.kt`

**Interfaces:**
- Produces: `Chroot.PARROT`, `Chroot.rootOnly: Boolean`. Parrot is apt-based (`usesPacman == false`, `usesApk == false`), so `Pkg.install/installCategory` take the apt branch unchanged.
- Behaviour: Chroots tab shows a Parrot card. With root: Create (uses `/data/local/chroots/parrot-core-arm64.tar.gz`; if missing, the card says "Push the Parrot rootfs first: frogger-build/fetch-parrot-rootfs.sh --push"), Mount, Shell, Expand — via the same scripts as Kali with `CHROOT=parrot`. Without root: card shows `R.string.parrot_needs_root` and no bootstrap button; `ProotRuntime` never bootstraps Parrot. Short label in `MainActivity.kt:263` = "Par".

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun parrotIsApt() { assertFalse(Chroot.PARROT.usesPacman); assertFalse(Chroot.PARROT.usesApk) }
@Test fun parrotNeedsRoot() { assertTrue(Chroot.PARROT.rootOnly); assertFalse(Chroot.KALI.rootOnly); assertFalse(Chroot.ALPINE.rootOnly) }
@Test fun parrotInstallUsesApt() = assertTrue(Pkg.install(Chroot.PARROT, "nmap").contains("apt"))
@Test fun parrotStoreIdRoundTrips() = assertEquals(Chroot.PARROT, Store.chroot("parrot"))
```

- [ ] **Step 2: Build → fails (unresolved `PARROT`).**
- [ ] **Step 3: Implement** the enum entry, `rootOnly`, every `when` branch, the card text and strings. Keep `-keep` rules: add `org.froggerpro.ryuheart.Chroot` to `proguard.flags` keep list if the test can't see `rootOnly` under R8.
- [ ] **Step 4: Run `ParrotChrootTest` + full suite.** Expected all `OK`.
- [ ] **Step 5: Verify on the phone** (UI dump): Chroots tab shows "Parrot" card; Create runs `parrot-create.sh` in a terminal tab (rootfs pushed in Task 1; if the image already exists from Task 1 the card shows Mount/Shell); Shell opens a Parrot prompt; "Run in" chips on Quick show Parrot.
- [ ] **Step 6: Commit** — "RyuHeart: Parrot chroot".

---

### Task 4: `kaeru-mode` AnonSurf probe, Dark refusal, and (if needed) our own routing

**Files:**
- Modify: `security-modes/kaeru-mode.sh`
- Modify: `docs/superpowers/notes/2026-11-30-anonsurf-spike.md` (append the rule signature used)

**Interfaces:**
- Consumes: spike verdict (Task 2 note).
- Produces (commands in the dispatch `case` at ~1234):
  - `kaeru-mode anonsurf-status` → prints `active`, `inactive` or `unknown`; exit 0 / 1 / 2. Detection: `VERDICT: stock` → AnonSurf's rule signature from the note; `VERDICT: own-routing` → presence of chain `KAERU_PARROT_OUT`. `unknown` when `iptables` is missing or errors.
  - **Only if `VERDICT: own-routing`:** `kaeru-mode parrot-tor start|stop` — start: mount Parrot if needed, start Parrot's `tor` in the chroot with `TransPort 9040` and `DNSPort 5353` (no systemd: `tor -f /etc/tor/torrc --RunAsDaemon 1`), create `KAERU_PARROT_NAT` (nat OUTPUT jump) and `KAERU_PARROT_OUT` (filter OUTPUT jump), redirecting TCP and UDP/53 from the chroot's Tor-routed traffic to 9040/5353 and rejecting other clearnet from it; the matching rule (owner `--uid-owner`/`--gid-owner` of the chroot's non-tor users vs. `debian-tor`) is the implementer's, recorded in the note. stop: delete only our jumps and chains, stop tor. Both idempotent.
  - `dark)` in `set_mode`: before `fw_tor_guard on`, if `anonsurf-status` is `active` → `die "AnonSurf is running in the Parrot chroot. Stop it first (RyuHeart → Parrot privacy, or: kaeru-mode parrot-tor stop / anonsurf stop)."`; if `unknown` → print a warning and continue.
  - `print_status` gains a line `anonsurf: active|inactive|unknown`.

- [ ] **Step 1: `sh -n security-modes/kaeru-mode.sh`** after edits → no output.
- [ ] **Step 2: Push to `/data/local/tmp/parrotfix/kaeru-mode` and run** `su -c 'sh /data/local/tmp/parrotfix/kaeru-mode anonsurf-status'` → `inactive`, exit 1.
- [ ] **Step 3: (own-routing only)** snapshot `iptables-save`/`ip6tables-save`; `… parrot-tor start`; `anonsurf-status` → `active`; inside Parrot `curl -s https://check.torproject.org/api/ip` → `"IsTor":true`; host `ping -c1 1.1.1.1` still works.
- [ ] **Step 4: Stop and diff** (Review Focus 1): `… parrot-tor stop` (or `anonsurf stop`); `diff` of `iptables-save` and `ip6tables-save` (comments and counters stripped) against the snapshot → empty; `anonsurf-status` → `inactive`.
- [ ] **Step 5: Dark refusal:** with routing active, `… set dark` → exits non-zero with the message, mode unchanged (`cat /data/local/kaeru/mode`). With `PATH` pointing `iptables` at a script that exits 1, `anonsurf-status` → `unknown` exit 2, and `set dark` prints the warning and proceeds (then `… set ops` to go back).
- [ ] **Step 6: Commit** `kaeru-mode.sh` + note — "kaeru-mode: AnonSurf probe, Dark refusal, Parrot Tor routing".

---

### Task 5: Parrot privacy card and the exclusion in RyuHeart

**Files:**
- Create: `src/org/froggerpro/ryuheart/ParrotPrivacy.kt` (`object PrivacyGate` + `@Composable fun ParrotPrivacyCard(model: AppModel)`)
- Modify: `src/org/froggerpro/ryuheart/Roles.kt` (`DarkQuick`: show the card) and the Parrot chroot card in `Screens.kt` (show the card)
- Modify: the OS-mode switch path in `AppModel.kt` (`switchOsMode`) for the "stop AnonSurf first?" confirm
- Modify: `res/values/strings.xml`
- Test: `tests/src/org/froggerpro/ryuheart/ParrotPrivacyTest.kt`

**Interfaces:**
- Consumes: `kaeru-mode anonsurf-status` / `parrot-tor` (Task 4), `Chroot.PARROT` (Task 3), `AppModel.run`, `Root.run`, `OsMode`.
- Produces:
  - `enum class AnonState { ACTIVE, INACTIVE, UNKNOWN }`; `object PrivacyGate { fun parseStatus(out: String, exit: Int): AnonState; fun canStartAnonSurf(osMode: OsMode?, state: AnonState): Boolean; fun startBlockedReason(osMode: OsMode?, state: AnonState): Int? /* string res id or null */; fun needsStopBeforeDark(state: AnonState): Boolean }`
  - Card buttons: Start / Stop / Status / Check Tor IP. Start/Stop run `anonsurf start|stop` (stock) or `kaeru-mode parrot-tor start|stop` (own-routing) — which one is a `const val` in `ParrotPrivacy.kt` set from the Task 2 verdict. Check Tor IP runs `curl -s https://check.torproject.org/api/ip` in Parrot.
  - `switchOsMode(OsMode.DARK)`: if `needsStopBeforeDark(state)` show "AnonSurf is running in Parrot. Stop it and switch to Dark mode?" → run stop, re-check, then switch; if state stays ACTIVE, abort with a message.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun darkBlocksStart() = assertFalse(PrivacyGate.canStartAnonSurf(OsMode.DARK, AnonState.INACTIVE))
@Test fun opsAllowsStart() = assertTrue(PrivacyGate.canStartAnonSurf(OsMode.OPS, AnonState.INACTIVE))
@Test fun unknownStateRefusesStart() = assertFalse(PrivacyGate.canStartAnonSurf(OsMode.OPS, AnonState.UNKNOWN))
@Test fun unknownModeRefusesStart() = assertFalse(PrivacyGate.canStartAnonSurf(null, AnonState.INACTIVE))
@Test fun activeNeedsStopBeforeDark() { assertTrue(PrivacyGate.needsStopBeforeDark(AnonState.ACTIVE)); assertFalse(PrivacyGate.needsStopBeforeDark(AnonState.UNKNOWN)) }
@Test fun parsesStatus() {
    assertEquals(AnonState.ACTIVE, PrivacyGate.parseStatus("active\n", 0))
    assertEquals(AnonState.INACTIVE, PrivacyGate.parseStatus("inactive", 1))
    assertEquals(AnonState.UNKNOWN, PrivacyGate.parseStatus("", 127))
}
@Test fun darkReasonIsTheSpecText() {
    val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    assertEquals("Dark mode's kill-switch only lets Tor apps (Orbot, Tor Browser) and VPNs out, so AnonSurf can't run. Leave Dark mode first.",
        ctx.getString(PrivacyGate.startBlockedReason(OsMode.DARK, AnonState.INACTIVE)!!))
}
```

- [ ] **Step 2: Build → fails.**
- [ ] **Step 3: Implement** `ParrotPrivacy.kt`, the card placements, the `switchOsMode` confirm, strings. Add `PrivacyGate` to `proguard.flags` keep list.
- [ ] **Step 4: Run `ParrotPrivacyTest` + full suite.** Expected all `OK`.
- [ ] **Step 5: Verify on the phone** (UI dump): in OPS, Parrot privacy card Start is enabled → Start → Status shows active → Check Tor IP shows `"IsTor":true`. Tap the DARK mode chip → confirm dialog text appears → accept → mode becomes Dark and status inactive; Start is now disabled and the reason text shows. Switch back to OPS.
- [ ] **Step 6: Commit** — "RyuHeart: Parrot privacy card, never alongside Dark mode".

---

### Task 6: Everything button with two confirmations

**Files:**
- Create: `src/org/froggerpro/ryuheart/Everything.kt` (`object Everything` + `@Composable fun EverythingButton(model: AppModel, c: Chroot)` and its two dialogs)
- Modify: `src/org/froggerpro/ryuheart/Chroots.kt` (`Pkg.everything(c: Chroot): String`)
- Modify: chroot cards in `Screens.kt` and the Packages screen (place the button)
- Modify: `res/values/strings.xml`, `proguard.flags` (keep `Everything`)
- Test: `tests/src/org/froggerpro/ryuheart/EverythingTest.kt`

**Interfaces:**
- Consumes: `Pkg.installCategory`, `ChrootTools.ALPINE_BUNDLES`, `AppModel.run`, `AppModel` expand flow (`AppModel.kt:228`), `Root.run`, chroot status (`model.status[c]`).
- Produces:
  - `Pkg.everything(c)`: KALI → `apt update && apt install -y -- kali-linux-everything`; PARROT → `apt update && apt install -y -- parrot-tools-full`; BLACKARCH → `ba-resolve blackarch && ba-install` (fallback `pacman -S --needed -- blackarch` when `ba-resolve` is missing, like `installCategory`); ALPINE → `apk update && apk add -- <all ALPINE_BUNDLES values joined>`.
  - `object Everything { val FALLBACK_GB: Map<Chroot, Int> /* KALI 40, BLACKARCH 30, PARROT 15, ALPINE 2 */; val FALLBACK_MINUTES: Map<Chroot, Int> /* KALI 240, BLACKARCH 180, PARROT 90, ALPINE 10 */; fun sizeQuery(c: Chroot): String; fun parseBytes(c: Chroot, output: String): Long?; fun gate(status: ChrootStatus?, rootOk: Boolean?): Int? /* reason string res or null = allowed */ }`
    - `sizeQuery`: apt → `apt-get --print-uris -qq install -- <pkg> | awk '{s+=$3} END{print s}'` (sum of download sizes); pacman → `pacman -Sp --print-format %s -- <pkgs> | awk '{s+=$1} END{print s}'`; apk → `apk fetch --simulate` sizes or fallback. Run with a 60 s timeout; on failure/empty use `FALLBACK_GB`.
    - `gate`: no root and `c.rootOnly` → needs-root reason; chroot not created → "Create the chroot first"; not mounted → "Mount the chroot first"; else null.
  - Dialog 1 "Are you sure?" and dialog 2 "Really sure?" both show: estimated download (GB), rough time (minutes), free space on `/data`, free space in the image (`df` inside the chroot). If image free < estimate, dialog 2 shows an "Expand first" button (existing expand flow). After the second yes: toast "OK, backdooring your system now…" and `model.run(c, "Everything (${c.label})", Pkg.everything(c))`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun everythingPackages() {
    assertTrue(Pkg.everything(Chroot.KALI).contains("kali-linux-everything"))
    assertTrue(Pkg.everything(Chroot.PARROT).contains("parrot-tools-full"))
    assertTrue(Pkg.everything(Chroot.BLACKARCH).contains("ba-resolve blackarch"))
    for (v in ChrootTools.ALPINE_BUNDLES.values) for (p in v.split(' ')) assertTrue(p, Pkg.everything(Chroot.ALPINE).contains(p))
}
@Test fun everythingIsValidShell() { for (c in Chroot.values()) assertEquals(0, ProcessBuilder("/system/bin/sh", "-n", "-c", Pkg.everything(c)).start().waitFor()) }
@Test fun sizeParseFallsBack() { assertNull(Everything.parseBytes(Chroot.KALI, "")); assertNull(Everything.parseBytes(Chroot.KALI, "E: Unable to locate package")) }
@Test fun sizeParseReadsSum() = assertEquals(123456789L, Everything.parseBytes(Chroot.KALI, "123456789\n"))
@Test fun everythingGateNeedsMountedChroot() {
    assertNotNull(Everything.gate(ChrootStatus(exists = false), rootOk = true))
    assertNotNull(Everything.gate(null, rootOk = true))
}
@Test fun toastIsTheSpecText() {
    val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    assertEquals("OK, backdooring your system now…", ctx.getString(R.string.everything_toast))
}
```
(Check `ChrootStatus`'s fields in `Chroots.kt:15` for the "mounted" flag name and add a mounted-but-allowed assertion with it.)

- [ ] **Step 2: Build → fails.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run `EverythingTest` + full suite.** Expected all `OK`.
- [ ] **Step 5: Verify on the phone** with **Alpine only** (small): Chroots → Alpine (mounted) → Everything → dialog 1 shows numbers → Continue → dialog 2 → Yes → toast text (UI dump within 2 s) and a terminal tab "Everything (Alpine)" running `apk add`. Let it finish. On Kali/BlackArch/Parrot only open dialog 1 and cancel (check numbers show; do not install).
- [ ] **Step 6: Commit** — "RyuHeart: Everything install with two confirmations".

---

### Task 7: End-to-end check

- [ ] **Step 1:** Unmount everything, mount Parrot from RyuHeart, open a Parrot shell, run a Red Team board tool with "Run in: Parrot" against `127.0.0.1` (engagement scope `127.0.0.0/8`) → output saved in the engagement folder.
- [ ] **Step 2:** Privacy card Start → Dark chip → confirm → Dark on, AnonSurf stopped, `iptables-save` diff vs. a snapshot taken before Start is empty apart from Dark's `KAERU_DARK_OUT`. Back to OPS.
- [ ] **Step 3:** `/dev/pts` on the phone is still `devpts`; RyuHeart terminal opens a pty.
- [ ] **Step 4:** Report results to the user; remind them the ROM needs a rebuild for the new scripts and `kaeru-mode` to replace the `/data/local/tmp/parrotfix/` copies.
