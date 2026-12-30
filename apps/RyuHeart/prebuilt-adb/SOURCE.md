# Prebuilt ADB client (RyuHeart App access)

`arm64-v8a/libryuadb.so` is built from `../native-adb/` and this tree's `external/boringssl` by
`../native-adb/build.sh`, which also runs a PC test against AOSP's own pairing code. It is prebuilt
because the platform does not let apps link `libcrypto_static`. License: GPL-3.0-only, with
BoringSSL inside (see `assets/licenses/NOTICE-native.txt`).

`arm64-v8a/libryupty.so` is a program, the terminal helper of `rish` and the ADB shell. It is built
from `../native-pty/ryupty.c` by `../native-pty/build.sh`, which tests it on the PC first. License:
GPL-3.0-only, no other code inside.

Run the script again and update this table after any change in `native-adb/` or `native-pty/`, and when a platform
update brings a security fix in BoringSSL.

| File | BoringSSL revision | SHA-256 |
|---|---|---|
| libryuadb.so | d32c35e573fc9c8dbe0436805cd557065892de4c | 7ef5fff1064e1e919c9e7eb1f643aa93015593c11ff3b3245362f871e155fd7b |
| libryupty.so | - | a07774b224ae15e3d7ac987f0d7f460ac3aa8eaaed1d016a2b98e4bc85e6b224 |
