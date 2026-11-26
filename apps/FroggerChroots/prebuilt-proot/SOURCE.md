# Prebuilt rootless-runtime binaries (RyuHeart ProotRuntime)

Unmodified arm64 binaries from **Termux packages** (termux/termux-packages), renamed with a
`k`/`kaeru` prefix so they ship as `jniLibs` and extract executable into the app's
`nativeLibraryDir`. They still carry Termux's build paths (`/data/data/com.termux/files/usr/...`
RUNPATH and proot loader path); ProotRuntime overrides those at run time.

**Pinned by SHA-256.** If any file changes, update this table only after re-checking the source.
Recorded 2026-11-26 from the files in this directory.

| File | Upstream | Version (from the binary) | License | SHA-256 |
|---|---|---|---|---|
| `libkaeru_proot.so` | termux/proot (Termux package `proot`) | 5.1.107 | GPL-2.0-or-later | `b0c11ce0bd9c8163390d0f97c4edd22474181f31c534bfcd2aaf736baa7053e1` |
| `libkaeru_loader.so` | termux/proot loader (`libexec/proot/loader`) | same build as proot | GPL-2.0-or-later | `1da54355333cca3fb6ee10e3b82a24df24fb230c99241ce83809bf9e240609b5` |
| `libktalloc.so` | Samba talloc (Termux package `libtalloc`) | not recorded in binary | LGPL-3.0-or-later | `6ce2b8eb72c82cd69d23d0538f80cbc1e7f781f612322ca5e578405a07ab2ecb` |
| `libkshmem.so` | termux/libandroid-shmem (Termux package `libandroid-shmem`) | not recorded in binary | BSD-3-Clause | `84475798e07c8174dbbfaec70a827fdb02f19ffa69a589380c13e7507fd0e731` |
| `libklzma.so` | XZ Utils liblzma (Termux package `liblzma`) | 5.8.4 | 0BSD / public domain | `bb77d221d07d1d301ffcab7c71558c9f61db1d4ae43c646f4714024a51d93953` |
| `libkaeru_xz.so` | XZ Utils `xz` (Termux package `xz-utils`) | 5.8.4 (links libklzma) | 0BSD / GPL-2.0+ parts | `76b9847a0615ac9b822c4a295013d05715fbae4d9c91a1ab0c660bc1bd88da4b` |

XZ Utils 5.8.4 is well past the backdoored 5.6.0/5.6.1 releases (CVE-2024-3094).

## Before distributing the standalone APK

proot is GPL-2.0 and talloc LGPL-3.0: ship their license texts and a written source offer (or the
exact termux-packages commit + source tarballs) with any APK or ROM that contains these files.
Not yet recorded: the termux-packages commit / .deb versions these came from, and the talloc and
libandroid-shmem versions. Record them here when the binaries are next refreshed.
