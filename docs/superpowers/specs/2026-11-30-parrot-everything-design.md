# Parrot chroot, AnonSurf/Dark-mode exclusion, and "Everything" installs — design

Date: 2026-11-30. Status: agreed in conversation, pending written approval.
Order: build after the Red Team board plan (`docs/superpowers/plans/2026-11-30-redteam-board.md`) finishes.

## Intent

Parrot is where the user started, and they value its privacy focus. Ryū KaeruOS feels like it is
missing Parrot. Add it as a **fourth chroot** beside Kali, BlackArch and Alpine, give its
privacy tooling (AnonSurf) a proper place without fighting the ROM's own Dark mode, and add an
**Everything** button to every chroot that installs that chroot's full tool set.

## Goals

- Parrot Security arm64 chroot, created, mounted, entered and expanded like the others.
- Parrot usable everywhere a chroot is chosen in RyuHeart ("Run in" chips, roles, Tools,
  Packages, Red Team board), apt-based like Kali.
- A Parrot privacy card in RyuHeart: AnonSurf start / stop / status and "check my Tor IP".
- AnonSurf and Dark mode can both be used but **never at the same time** (user choice C).
- An Everything button per chroot, behind **two confirmations**.

## Non-goals

- Replacing Alpine. Alpine stays: it is RyuHeart's no-root (PRoot) fallback and the standalone
  APK's bootstrap rootfs.
- Parrot under PRoot / the standalone APK (root-only, like Kali and BlackArch).
- Making AnonSurf drive Dark mode (choice B) or Dark mode drive AnonSurf.
- An Everything set for NetHunter's own app-managed Kali beyond what RyuHeart already installs.

## Anti-goals

- Two firewall managers active at once (AnonSurf's iptables rules and `kaeru-mode`'s Tor
  kill-switch). That can leak clearnet traffic or cut the phone off.
- An Everything install that starts without the user seeing the size/time cost twice.
- Anything that weakens today's `/dev/pts` fix (chroot binds must stay private; use the shared
  `ba-mount.sh`).

## Approaches considered

| | Approach | Outcome |
|---|---|---|
| Extend the existing chroot tooling | `parrot-create.sh` beside `kali-create.sh`, a `parrot` profile in `ba-common.sh`, a `PARROT` entry in RyuHeart's `Chroot` enum, the shared mount/umount/expand scripts | **Chosen**: one code path for all chroots, inherits the `/dev/pts` fix |
| Run Parrot through NetHunter's chroot manager | Ties Parrot to the NetHunter app and its own (unfixed) mount logic | Rejected |
| A separate Parrot app | Duplicates RyuHeart's terminal/chroots (same reason the Red Team app was folded in) | Rejected |

Privacy: A (Parrot tools only, Dark mode owns privacy), B (AnonSurf drives Dark mode),
**C (both available, mutually exclusive) — chosen by the user.**

## How it works today (relevant code)

- `chroots/ba-common.sh`: `CHROOT` profiles (`blackarch`, `kali`, `alpine`) set `BA_IMG`,
  `BA_MNT`, `BA_ROOTFS_CHECK`, `BA_KEEP_IMAGE`; `ba_make_private` (new today) keeps binds private.
- `chroots/kali-create.sh` / `alpine-create.sh`: create a sparse ext4 image from a pinned,
  sha256-checked rootfs tarball (`$TARBALL.sha256`), refuse to overwrite.
- `chroots/ba-mount.sh`, `ba-umount.sh`, `ba-expand.sh`, `ba-enter.sh`: shared by all profiles.
- RyuHeart `Chroots.kt`: `enum class Chroot(id, label)` with `usesPacman` (BlackArch) and
  `usesApk` (Alpine); everything else is apt. `Pkg.installCategory(c, category)` installs a
  category (`ba-resolve` for BlackArch, `apt install` for apt, `ALPINE_BUNDLES` for Alpine).
  71 references to `Chroot.*` / `Chroot.values()` across RyuHeart.
- `security-modes/kaeru-mode.sh`: mode `dark)` turns on `fw_tor_guard on` (outbound Tor
  kill-switch), SELinux enforcing, disables ADB; `/data/local/kaeru/mode` holds the current mode.
- Host side, `frogger-build/fetch-privacy-apps.sh` shows the project's pattern for pinned,
  sha-checked downloads.

## Design

### Parrot chroot

- **Rootfs source:** Parrot's official arm64 base image `parrotsec/core` (Docker Hub). A host
  script `frogger-build/fetch-parrot-rootfs.sh` pulls the arm64 image by **pinned digest**
  (skopeo or podman), flattens it to `parrot-core-arm64.tar.gz`, writes
  `parrot-core-arm64.tar.gz.sha256`, and pushes both to `/data/local/chroots/` on the phone.
  (Builder may instead debootstrap from Parrot's repo per their "Development Environment Setup"
  docs if the image route fails; keep pinning + sha either way.)
- **`ba-common.sh`:** new `parrot` profile: `BA_IMG=$BA_DIR/parrot.img`,
  `BA_MNT=$BA_DIR/parrot`, `BA_ROOTFS_CHECK=/usr/bin/apt`, `BA_KEEP_IMAGE=0`.
- **`chroots/parrot-create.sh`:** modelled on `kali-create.sh` (sha check, refuse overwrite,
  sparse image), default size **32G** (sparse, so unused space costs nothing; Everything still
  offers Expand when needed — builder-check call); after extraction, set up `/etc/resolv.conf` handling
  like the others and run `apt update` once.
- Ship `parrot-create.sh` in `/system_ext/bin` like the other create scripts (device.mk), and
  add it to RyuHeart's bundled script assets (symlink in `apps/RyuHeart/assets/scripts/`).

### RyuHeart

- `Chroot` gains `PARROT("parrot", "Parrot")`; apt paths apply (not pacman, not apk). Every
  `when (chroot)` / per-chroot table gets a Parrot branch; role tools use their `kaliPkg`
  names for Parrot (both Debian-based) unless a tool needs a different package name.
- Chroots tab: Parrot card with Create (pick the pushed tarball), Mount, Shell, Expand, like Kali.

### Parrot privacy card (AnonSurf) and mutual exclusion with Dark mode

- Shown in the Dark role and on the Parrot chroot card: **Start AnonSurf**, **Stop AnonSurf**,
  **Status**, **Check Tor IP** — each runs in the Parrot chroot via `AppModel.run`
  (`anonsurf start|stop|status`; install-if-missing for `anonsurf`).
- **RyuHeart side:** while OS mode is Dark (`/data/local/kaeru/mode` = `dark`), Start AnonSurf
  is disabled with the reason "Dark mode's kill-switch only lets Tor apps (Orbot, Tor Browser)
  and VPNs out, so AnonSurf can't run. Leave Dark mode first." (Dark mode is a kill-switch,
  not a Tor router: `fw_tor_guard on` rejects everything except loopback, tun/wg, DHCP and the
  UIDs from `detect_tor_uids`; it does not redirect traffic.)
  Switching to Dark mode while AnonSurf is running shows "AnonSurf is running in Parrot. Stop it
  and switch to Dark mode?" → runs `anonsurf stop`, verifies, then switches.
- **ROM side (catches AnonSurf started by hand):** `kaeru-mode` gets `anonsurf_active()` that
  checks for AnonSurf's iptables rules in the global network namespace (the builder confirms
  the exact chain/rule signature from AnonSurf's source) and, in `dark)`, refuses with a clear
  message when it finds them. `kaeru-mode status` reports AnonSurf as active/inactive.
- How "AnonSurf running" is detected is one helper used by both sides
  (`kaeru-mode anonsurf-status`, exit 0 = active).

### Everything button

- On each chroot card (Chroots tab) and in Packages: **Everything**.
- Package set per chroot:
  - Kali: `kali-linux-everything`
  - BlackArch: the full `blackarch` group through `ba-resolve blackarch && ba-install`
    (skips tools that don't build on aarch64)
  - Parrot: `parrot-tools-full`
  - Alpine: every bundle in `ALPINE_BUNDLES`
- **Two confirmations (user decision):**
  1. "Are you sure?" — shows rough download size and time, free space on `/data`, and free
     space in the chroot image.
  2. "Really sure?" — same numbers; if the image is too small, offers Expand first
     (`ba-expand.sh`).
  After the second yes: toast **"OK, backdooring your system now…"** (user's wording; it only
  installs packages) and the install runs in a terminal tab so it can be watched and stopped.
- Size estimates: from the package manager where possible (`apt-get -s` / `apt install
  --print-uris` summing sizes, `pacman -Sp --print-format %s`), falling back to fixed rough
  figures per chroot if that query fails or takes over 60 s.

## Constraints

- Root-only for Parrot. All shell values quoted with `Root.q()`.
- Same pinning/sha rules as other downloaded artifacts; no unpinned "latest" pulls in scripts.
- Validate sepolicy if new labels are needed for `parrot.img` (reuse
  `frogger_chroot_image_file`).
- The Red Team board's engagement scope guard (Task 9 of that plan) applies to Parrot tools too.

### AnonSurf feasibility spike and fallback (user decision, 2026-11-30)

Stock AnonSurf assumes systemd, resolvconf and a full Parrot desktop, and flushes the global
iptables tables, which on the phone belong to Android's netd. **First step of the build is a
throwaway spike** on the phone: run stock AnonSurf in the Parrot chroot with a saved copy of
`iptables-save` / `ip6tables-save` to restore from, and check (1) it starts without systemd,
(2) Android networking survives (netd chains intact, Wi-Fi/mobile data still work), (3) traffic
from the chroot exits via Tor. Restore the saved rules immediately after.

- **If all three pass:** the card wraps stock `anonsurf start|stop|status`.
- **If any fails (user choice: "our own AnonSurf"):** RyuHeart ships its own AnonSurf-style
  routing for the Parrot chroot: start Parrot's `tor` (TransPort + DNSPort, no systemd), and add
  rules in **our own chains** only (e.g. `KAERU_PARROT_NAT` / `KAERU_PARROT_OUT`, jumped to from
  OUTPUT, matched on the chroot's Tor-routed UIDs/GIDs), redirecting the chroot's TCP and DNS to
  Tor and rejecting other clearnet from the chroot. Never flush or reorder netd's chains. Same
  Start / Stop / Status / Check Tor IP card. `kaeru-mode anonsurf-status` then detects our
  chains, which makes detection exact.
- Either way the Dark-mode exclusion above applies unchanged.

## Builder-check calls (2026-11-30)

- Parrot is **not** mounted at boot and gets no entry in `chroot-image-mount.sh` /
  `init.frogger-chroot.rc`; it is mounted on demand like BlackArch and Alpine. "Like Kali" in this
  doc only means apt-based. The BlackArch-only block in `ba-mount.sh` (copying `ba-resolve` /
  `ba-install` into the chroot) does not apply to Parrot.
- Scripts live in `device/nothing/FroggerPro/chroots/` (canonical) and ship via
  `chroots/Android.bp` like the others. `StandaloneBootstrap.kt`'s ROM-version presence check is
  **not** changed (Parrot is root-only; no forced re-bootstrap on older ROMs).
- `parrot.img` must get the same SELinux label as the other images: the builder checks how
  `frogger_chroot_image_file` is assigned and extends it to `parrot.img` if it is by name.
- Rootfs: `parrotsec/core` arm64 by a digest the builder picks and pins; `parrot-tools-full`
  comes from Parrot's apt repo, so the core image is enough.
- RyuHeart reads the mode from `kaeru-mode` (root) and calls `kaeru-mode anonsurf-status` for
  AnonSurf state. Failure handling: if AnonSurf state can't be determined, **entering Dark mode
  proceeds with a warning** (Dark is the safer state), and **starting AnonSurf from RyuHeart is
  refused** until the mode is known. AnonSurf started by hand while already in Dark mode is
  blocked by Dark's kill-switch anyway; `kaeru-mode status` reports it.
- Dark mode does **not** learn to allow the Parrot chroot's Tor UID (that would be a separate
  feature).
- The Red Team scope guard checks `$TARGET/$URL/$DOMAIN/$ONION` in any command whatever the
  chroot, so Parrot is covered without extra mapping; Parrot appears in the board's chroot chips
  once the `Chroot` enum has it.

## Left to the builder

- skopeo vs podman vs debootstrap for producing the tarball (keep it pinned and sha-checked).
- Exact AnonSurf rule signature for detection.
- Per-tool package-name overrides for Parrot.
- Fallback size figures for the Everything dialog.
