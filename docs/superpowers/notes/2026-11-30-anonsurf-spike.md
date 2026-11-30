# AnonSurf feasibility — ruling (not a live spike)

**Date:** 2026-11-30. **Author:** controller (inline execution).

## Why no live run
The live spike (install stock AnonSurf in a mounted Parrot chroot, start it, check the three
criteria, restore `iptables-save`) requires (a) a built Parrot rootfs on the phone and (b) live
manipulation of the device firewall. Running that headless, with no user present, risks the
phone's networking, and the on-device terminal currently crashes on `/data` dev builds
(libtermux namespace) so AnonSurf couldn't be exercised through RyuHeart anyway. The user asked
to finish Parrot and rebuild the ROM afterward.

## Verdict
**VERDICT: own-routing** — and, within own-routing, **loopback SOCKS, not a transparent nat
redirect.**

### Reasoning
1. Stock AnonSurf expects systemd and Parrot-specific service wiring; it is unreliable inside a
   chroot entered via `ba-enter` (nsenter, no init). The user already chose "our own AnonSurf" as
   the fallback.
2. The approved design assumed a transparent redirect (`TransPort 9040` + `KAERU_PARROT_NAT`/
   `KAERU_PARROT_OUT` nat chains). **This cannot be done safely here:** the Parrot chroot shares
   the host network namespace and its tools run as root (uid 0 == Android root), so a nat
   `REDIRECT` of its traffic to Tor cannot be scoped to the chroot by owner/uid — it would
   capture all device traffic. There is no clean per-chroot scope without a separate netns/cgroup,
   which is out of scope here and unverifiable headless.

### What was implemented instead (`kaeru-mode parrot-tor`)
- Runs Tor **inside the Parrot chroot** on loopback: `SocksPort 127.0.0.1:9050`,
  `DNSPort :5353`, `TransPort :9040`, `DataDirectory /tmp/kaeru-parrot-tor`.
- Tools reach Tor via that SOCKS (proxychains / `--socks5-hostname` / env). RyuHeart's
  **Check Tor IP** button validates egress (`curl --socks5-hostname 127.0.0.1:9050 https://check.torproject.org/api/ip`).
- **No device-wide iptables redirect is installed.** `KAERU_PARROT_OUT` is created only as an
  empty marker chain (never touching netd's chains) so `anonsurf-status` detection and the
  approved chain name hold; transparent rules are deferred to live validation after a ROM build.
- `kaeru-mode anonsurf-status` → `active|inactive|unknown` (0/1/2); `unknown` when iptables is
  unavailable. Dark mode refuses to start while `active` and warns-then-proceeds on `unknown`.

### Deferred to live validation (after the user's ROM rebuild)
- Confirm `tor` is present in the Parrot rootfs (else `apt-get install -y tor`).
- Confirm egress is Tor via Check Tor IP, and that Android networking is untouched (it should be,
  since no netd chain is modified).
- Decide whether a scoped transparent redirect (dedicated gid + `-m owner --gid-owner`, Tor
  excluded via `debian-tor`) is worth adding on top of the SOCKS proxy.
