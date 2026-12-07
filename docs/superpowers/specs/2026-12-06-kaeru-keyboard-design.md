# KaeruKeyboard: everyday keyboard with a terminal mode and Kaeru panel

Status: design approved in conversation 2026-12-06 (approach A), awaiting doc review.

## Intent

Ryū KaeruOS needs one keyboard that is good for everyday typing (suggestions, autocorrect,
dictionaries) **and** good in terminals (Ctrl/Alt/Esc/Tab/arrows, no autocorrect mangling
commands), with a panel that reaches Kaeru apps and tools without leaving the current app.
Today the ROM ships stock Lineage LatinIME; terminal keys exist only inside RyuHeart's own
extra-keys row (`apps/RyuHeart/src/org/froggerpro/ryuheart/TerminalScreen.kt`), so chroot
shells in any other app get none of them. The owner's bar: "it better be good". It has to feel
like a finished daily keyboard, not a demo.

## Goals

- Replace LatinIME in the ROM with `KaeruKeyboard`, built from source with the ROM like every
  other Kaeru app (`apps/KaeruKeyboard`, Soong).
- Keep LatinIME's typing quality: suggestions, autocorrect, the dictionaries the ROM already
  ships, all its existing layouts/languages and settings.
- **Terminal mode**: automatic in terminal fields, togglable by hand, with a permanent terminal
  key row, sticky modifiers, and saved RyuHeart commands.
- **Kaeru panel**: launch Kaeru apps, RyuHeart roles/shell, OS postures, and local clipboard
  history from the keyboard.
- Kaeru look (dark Material colors matching `apps/KaeruCommon/.../KaeruTheme.kt`).

## Non-goals

- Swipe/gesture typing (AOSP's gesture engine is proprietary; not in the tree).
- Voice typing.
- A standalone APK for non-ROM phones (possible later; ROM-only now).
- Rewriting LatinIME's engine or UI toolkit (stays Java/Views; new parts may be Kotlin).

## Anti-goals (failure even if it "works")

- Any network access: the keyboard must not have `INTERNET` permission.
- Learning, storing, or showing anything typed in password fields or in terminal mode.
- The Kaeru panel, saved commands, or clipboard history being reachable from the lock screen
  (an IME is shown on the keyguard for PIN/password entry).
- Other apps being able to trigger RyuHeart roles/postures through the new bridge.
- Breaking normal typing: suggestions, autocorrect, language switch, emoji, settings must work
  as well as stock LatinIME.

## Constraints

- Owner builds; tooling here edits and audits only (no `m`/`brunch` runs from Claude).
- Source base: `packages/inputmethods/LatinIME` (Apache-2.0, AOSP, Lineage-maintained). The fork
  keeps its NOTICE/licence; new Kaeru files carry the repo's SPDX header (GPL-3.0-only is fine
  for new files; keep Apache-2.0 on forked files).
- Native lib: reuse the tree's `libjni_latinime` (do not fork native code).
- RyuHeart's intents are guarded by a per-install token (`Launch.trusted`, `Launch.kt:59`), so
  the keyboard cannot reuse them directly.

## Approaches considered

| | Approach | Trade-off |
|---|---|---|
| **A (picked)** | Fork Lineage LatinIME into `apps/KaeruKeyboard`, override LatinIME | Builds with the ROM, keeps shipped dictionaries; older, large Java codebase, no swipe |
| B | Fork HeliBoard (GPL-3, modern AOSP-derived) | More features out of the box; Gradle build outside the tree, shipped as prebuilt, two builds per update |
| C | Write from scratch | Suggestion engine is the expensive part; dropped |

Owner picked **A** because it matches how every other Kaeru app is built and shipped.

## Design

### 1. Packaging

- Copy `packages/inputmethods/LatinIME/java` (+ `common`, needed `res`) into
  `device/nothing/FroggerPro/apps/KaeruKeyboard`. Package/applicationId:
  `org.froggerpro.keyboard`. Keep the internal Java package `com.android.inputmethod.*`
  (renaming every class buys nothing and makes upstream diffs unreadable).
- `android_app { name: "KaeruKeyboard", overrides: ["LatinIME"], jni_libs: ["libjni_latinime"],
  system_ext_specific: true, certificate: default (release key, same as RyuHeart) }`.
- Add to `PRODUCT_PACKAGES`; set it as default IME:
  `ro.com.android.default_input_method`/`def_input_method` overlay or
  `PRODUCT_SYSTEM_DEFAULT_PROPERTIES` (`persist.sys.default_ime` not used on 17, use the
  `config_defaultInputMethod`-equivalent the tree already uses for LatinIME, builder to verify).
- Dictionaries: keep using the ones the ROM ships for LatinIME (`dictionaries/`, Lineage
  `common_mobile_full.mk`); include them in the fork the same way (`aaptflags: ["-0 .dict"]`).
- Manifest: remove `INTERNET` if present; keep `READ_USER_DICTIONARY`/`VIBRATE` etc. Add
  `<uses-permission org.froggerpro.permission.KAERU_BRIDGE>`.

### 2. Terminal mode

Detection, in `LatinIME.onStartInputView` / `InputAttributes`:

- ON automatically when the field is `TYPE_NULL`, or `TYPE_TEXT_VARIATION_VISIBLE_PASSWORD`
  combined with `TYPE_TEXT_FLAG_NO_SUGGESTIONS` (what Termux's `TerminalView` reports, see
  `apps/RyuHeart/third_party/termux/.../TerminalView.java:302-324`), or the host package is on a
  small built-in list (RyuHeart, Termux, ConnectBot, JuiceSSH).
- Per-app manual override from the toolbar (force on / force off), remembered per package.
- OFF for real password fields (`TYPE_TEXT_VARIATION_PASSWORD`, `WEB_PASSWORD`, numeric
  password); those keep stock behaviour.

While ON:

- Suggestions strip hidden, autocorrect/auto-capitalise/auto-space/double-space-period off,
  personal dictionary and history learning off (nothing typed is recorded).
- Permanent row above the letters:
  `Ctrl Alt Esc Tab ← ↓ ↑ → | ~ / -`
  - Long-press: `←`=Home, `→`=End, `↑`=PgUp, `↓`=PgDn, `-`=`_`, `/`=`\`, `|`=`&`, `~`=`` ` ``.
- Sticky modifiers: tap = next key only (highlighted), double-tap = locked (filled), tap again
  = off. Ctrl+letter sends the control character / `KeyEvent` with `META_CTRL_ON`; Alt sends
  ESC-prefix (matches RyuHeart's existing `ExtraKeys` behaviour so muscle memory carries over).
- Key output uses `sendKeyEvent` with proper `KeyEvent`s (DPAD/ESC/TAB/MOVE_HOME… + meta state)
  so apps that read hardware keys (Termux, SSH clients) work; plain text via `commitText`.
- **Commands** button (terminal mode only): list of the owner's RyuHeart saved favorite
  commands; tap inserts the command text (no Enter, so it can be edited first).

### 3. Kaeru toolbar and panel

- A slim toolbar replaces the empty left/right of the suggestion strip when there are no
  suggestions, or is always reachable via a Kaeru-emblem key: `[Kaeru] [Term on/off] [Clip]
  [Commands*] … [Settings]` (*terminal mode only).
- Kaeru panel swaps the key area for a grid (same height as the keyboard):

```
┌──────────────────────────────────────────┐
│ Kaeru                                 ✕ │
│ RyuHeart  Files  Dolphy  OSINT  Recon  … │  apps (installed Kaeru apps only)
│ Shell  Blue  OSINT  Mobile  Dark  RF     │  RyuHeart roles (same as QS tiles)
│ Postures: Ops Dark Hardened Lab RF       │  OsMode (SecurityModes.kt:64)
│ Clipboard history                        │
└──────────────────────────────────────────┘
```

- Apps: launch intents for installed `org.froggerpro.*` apps (RyuHeart, Files, Dolphy, OSINT,
  PrivacyAudit, Recon, Glyph), hidden when not installed.
- Roles/shell/postures go through the RyuHeart bridge (section 4). Postures show RyuHeart's
  normal confirmation screen; the keyboard never applies a posture silently.
- Clipboard history: last 20 clips, **in memory only**, cleared on screen lock and when the IME
  process dies; never records clips while a password field is active, and skips clips flagged
  sensitive (`ClipDescription.EXTRA_IS_SENSITIVE`). Clips copied in terminal mode are kept (copying
  command output is the common case), still in memory only.

### 4. RyuHeart bridge (small RyuHeart change)

- New signature permission in RyuHeart: `org.froggerpro.permission.KAERU_BRIDGE`
  (`protectionLevel="signature"`).
- New exported activity `KeyboardBridgeActivity` in RyuHeart, `android:permission` = that
  permission, no UI; it validates the requested action (`shell`, `role:<ROLE>`, `osmode:<id>`)
  against the enums and forwards to `Launch.shellIntent/roleIntent/osModeIntent` (which add the
  real token). Unknown values are dropped.
- New read-only `ContentProvider` `org.froggerpro.ryuheart.favorites`, `readPermission` = same
  permission, returning `id, title, command, chroot` for saved favorites. No write path.

### 5. Lock screen

- When `KeyguardManager.isKeyguardLocked` (checked on every `onStartInputView` and on
  `ACTION_SCREEN_OFF`/`USER_PRESENT`): Kaeru key, panel, Commands and Clipboard are hidden;
  clipboard history is wiped on screen off. Typing (PIN/password) works normally.

### 6. Look

- Kaeru theme as a new keyboard theme set as default (dark surface, Kaeru green accent from
  `KaeruTheme.kt`); stock LatinIME themes remain selectable in settings.
- Settings screen gains a "Kaeru" section: terminal-mode auto-detect on/off, app list override,
  clipboard history on/off, haptics for terminal row.

## Left to the builder

- Exact mechanism for the default-IME setting on Lineage 24 (verify what the tree uses for
  LatinIME and mirror it).
- Which LatinIME resources must be copied vs referenced; keeping `latinime-common` as a dep vs
  forking it.
- Toolbar placement inside `SuggestionStripView` vs a new view above `MainKeyboardView`.
- Icons (vector drawables in the Kaeru style).

## Verification (owner runs the build)

- Build: `KaeruKeyboard` compiles; LatinIME no longer installed (`overrides`).
- On device: default IME is KaeruKeyboard; typing/suggestions in Messages; terminal mode turns
  on in RyuHeart's terminal; Ctrl-C, arrows, Tab completion and Esc work in a chroot shell;
  password field has no suggestions and no Kaeru panel on the lock screen; `dumpsys package
  org.froggerpro.keyboard` shows no INTERNET; a non-Kaeru app cannot start
  `KeyboardBridgeActivity` (`am start` from shell is refused).
