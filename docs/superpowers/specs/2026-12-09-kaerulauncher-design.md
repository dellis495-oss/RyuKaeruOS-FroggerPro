# KaeruLauncher: Ryū KaeruOS home screen, replacing Trebuchet

Status: design agreed in conversation 2026-12-09 (approach 1, fork now, replace later), awaiting
doc review. Mockups: `/home/reaper/frogger/.superpowers/brainstorm/86092-1796828511/content/`
(`home-layout-v3.html` is the agreed one).

## Intent

RyuHeart is the centre of Ryū KaeruOS, but the home screen is still Lineage's Trebuchet with a
colour overlay (`overlay/FroggerLauncherOverlay`). The owner wants the ROM's home screen to be
its own: a Nova-style grid for everyday use, a T-UI-style terminal one swipe away, and the
Kaeru suite (with live RyuHeart status and Burn) one swipe the other way.

The long-term goal is **to own every line of the launcher**. The owner chose to get there in
stages: fork Launcher3 now so gestures, recents and animations keep working on day one, and
replace the forked parts with Kaeru code over time until no Launcher3 code is left. So the
design matters as much for *how new code sits next to the fork* as for what the user sees.

## Goals

- Trebuchet (`Launcher3QuickStep`, `Launcher3Overlay`) and `FroggerLauncherOverlay` are gone from
  the build. `KaeruLauncher` (`apps/KaeruLauncher`) is the only home app and the recents/gesture
  provider.
- Gesture navigation, 3-button navigation, recents, split screen, app open/close animations
  and predictive back work exactly as they do with Trebuchet today.
- Home layout (agreed mockup v3):
  - **Home**: one page, Nova-style icon grid with clock and dock.
  - **Swipe right on home**: all-apps drawer slides in from the left (A–Z, search).
  - **Swipe left on home**: Kaeru panel slides in from the right.
  - **Swipe up on home**: terminal rises from the bottom, keyboard open.
  - **Swipe down on home**: notification shade.
- **Kaeru panel**: live status (chroots, posture, Tor), Kaeru suite icons, role boards,
  user-editable Shortcuts, and a **hold-only Burn** tile.
- **Terminal**: T-UI-style command line that launches apps and drives RyuHeart through the
  bridge.
- Nova-style customisation for grid, dock, drawer and icons.
- Dark-only KaeruColors look (`apps/KaeruCommon/.../KaeruTheme.kt`), like every other Kaeru app.
- All new code lives in Kaeru modules behind Kaeru-owned interfaces, so Launcher3 pieces can be
  swapped out one at a time.

## Non-goals (for this project)

- Rewriting recents, gesture handling or app-transition animations. They stay as forked
  Launcher3 code until a later milestone replaces them.
- Multiple home pages (left/right swipes belong to the panels).
- Google feed / `-1` screen, At-a-Glance, Google search bar.
- A standalone APK for other ROMs.
- Running real shells in the launcher. The terminal is a command line *for the launcher*;
  real shells open in RyuHeart.

## Anti-goals (failure even if it "works")

- Gestures or recents that are worse than Trebuchet today (stutter, missing animations, broken
  recents button in 3-button mode).
- The launcher gaining RyuHeart's powers: no root, Shizuku, chroot or wipe code in the launcher
  process. Everything goes through RyuHeart's signature-guarded bridge.
- Burn firing from a stray touch, or from anything other than a deliberate hold.
- Any app that isn't signed with the ROM key being able to trigger Burn, roles, postures or
  read status through the new bridge actions.
- Kaeru panel, terminal or status reachable while the device is locked.
- New Kaeru features written *into* Launcher3 classes so that removing Launcher3 later means
  untangling them.
- `INTERNET` permission in the launcher.

## Constraints (found in the tree)

- Trebuchet is added by `vendor/lineage/config/common_mobile.mk` (`Launcher3QuickStep`,
  `Launcher3Overlay`) and `build/make/target/product/handheld_system_ext.mk`.
  `Launcher3QuickStep` already uses `overrides: ["Home","Launcher2","Launcher3","QuickSearchBox"]`.
- SystemUI binds to the recents provider's `android.intent.action.QUICKSTEP_SERVICE`
  (`TouchInteractionService`, via `LauncherProxyService`). **SystemUI has no fallback recents
  in this tree**, so the replacement must ship that service.
- Framework configs that name the launcher package (`frameworks/base/core/res/res/values/config.xml`):
  `config_recentsComponentName` (`com.android.launcher3/com.android.quickstep.RecentsActivity`),
  `config_secondaryHomePackage` (`com.android.launcher3`),
  `config_desktopHomePackageFreeformActivities` (`com.android.launcher3.settings.SettingsActivity`).
  SystemUI: `launcher_overlayable_package` (`com.android.launcher3`).
- Launcher3 needs `platform_apis`, `privileged: true`, `system_ext_specific: true` and its
  privapp allowlist (`privapp_whitelist_com.android.launcher3[-extra]`).
- Launcher3 source: `packages/apps/Launcher3` (~2,200 Java/Kotlin files; `src`, `quickstep`,
  `shared`, `modules`, `dagger`, protolog and proto build rules).
- RyuHeart already has `org.froggerpro.permission.KAERU_BRIDGE` (signature),
  `KeyboardBridgeActivity` (actions: `shell`, `role:<ROLE>`, `osmode:<id>`, parsed by
  `BridgeAction.Parser`) and `FavoritesProvider`. Burn exists as `AppModel.burnDarkSession()`
  → `KaeruMode.burn()` (`kaeru-mode burn`). RyuHeart and the Kaeru apps use the default
  release certificate; KaeruLauncher must use the same one.
- Lineage 24 tree; the owner runs the build (`brunch FroggerPro user`).

## Approaches considered

1. **Fork Launcher3 into KaeruLauncher, replace pieces over time** (chosen). Copy Launcher3,
   rename the app, remove Trebuchet. Everything works on day one, including interactive gestures.
   Cost: a large inherited codebase and upstream merges for as long as forked parts remain.
2. **New launcher from scratch plus our own recents/gesture service.** Every line is ours from
   the start, but it means rebuilding `TouchInteractionService`, input consumers, the recents UI
   and transitions on hidden platform APIs. Months of work, with worse gestures for a long time.
   The owner first picked this, then switched to (1) as the path *towards* it.
3. **Launcher from scratch, 3-button navigation only.** Ruled out: even the recents button
   goes through the Quickstep service, so it doesn't avoid the hard part.

## Design

### 1. Packaging and removing Trebuchet

- Copy `packages/apps/Launcher3` into `apps/KaeruLauncher/launcher3/` (the forked part). New
  Kaeru code goes in sibling folders (section 2). Keep the internal Java/Kotlin packages
  `com.android.launcher3.*` / `com.android.quickstep.*`; renaming thousands of classes buys
  nothing and makes upstream diffs unreadable (same call as KaeruKeyboard).
- Rename every Soong module in the copied `Android.bp` with a `kaeru-` / `KaeruLauncher` prefix
  so it doesn't clash with `packages/apps/Launcher3`, which stays in the tree untouched.
- `android_app { name: "KaeruLauncher" }` built from the QuickStep variant:
  `package_name`/manifest package `org.froggerpro.launcher`, `platform_apis: true`,
  `privileged: true`, `system_ext_specific: true`, default (release) certificate,
  `overrides: ["Launcher3QuickStep", "Launcher3QuickStepGo", "Launcher3Overlay",
  "Home", "Launcher2", "Launcher3", "QuickSearchBox"]`.
- Own privapp allowlist `privapp_whitelist_org.froggerpro.launcher` (copy of the Launcher3 ones
  with the new package name), installed to `system_ext/etc/permissions`.
- `device.mk`: add `KaeruLauncher` to `PRODUCT_PACKAGES`; remove `FroggerLauncherOverlay`.
  `overrides` keeps Trebuchet out without editing `vendor/lineage`. If the build still installs
  it, the builder adds a `PRODUCT_PACKAGES` removal in `device.mk` and says why.
- `FroggerFrameworkOverlay`: set `config_recentsComponentName` to
  `org.froggerpro.launcher/com.android.quickstep.RecentsActivity`, `config_secondaryHomePackage`
  to `org.froggerpro.launcher`, and the desktop freeform list to the forked SettingsActivity.
- `FroggerSystemUIOverlay`: `launcher_overlayable_package` → `org.froggerpro.launcher`.
- Default home: KaeruLauncher is the only HOME app on the system image, so the role defaults to
  it. Set the default role holder explicitly if the tree has a mechanism for it (builder to check).
- Remove Lineage/Trebuchet branding strings and icons from the fork; label "Kaeru Launcher".
- Manifest: no `INTERNET`; add `<uses-permission org.froggerpro.permission.KAERU_BRIDGE>`.

### 2. Module layout (how the fork gets replaced later)

```
apps/KaeruLauncher/
  launcher3/          forked Launcher3 (Quickstep), changed as little as possible
  kaeru-api/          Kaeru-owned interfaces the rest of the app talks to
  kaeru-home/         home page, side panels, swipe routing
  kaeru-terminal/     command line, parser, commands, history
  kaeru-panel/        Kaeru panel, status, shortcuts, Burn
  kaeru-bridge/       client for RyuHeart's KAERU_BRIDGE (actions + status)
  kaeru-settings/     Nova-style settings screens
```

- `kaeru-api` defines what the new code needs from "a launcher": `AppCatalog` (installed apps,
  icons, labels, launch), `HomeLayoutStore` (grid/dock items), `IconProvider` (icon packs,
  shapes), `PanelHost` (open/close side and bottom panels). The first implementations are thin
  adapters over Launcher3 (`LauncherAppState`, `IconCache`, model DB). Later milestones replace
  an adapter with Kaeru code without touching the features that use it.
- Kaeru modules never import `com.android.launcher3.*` directly. Only the adapters in
  `launcher3/` (or a `kaeru-adapters` folder inside it) do. A lint/grep check in
  `apps/KaeruLauncher/tools/` enforces this.
- Edits to forked files are minimal and marked `// KAERU:` so they're easy to find at merge and
  replacement time.
- New UI is Kotlin + Compose (matching the other Kaeru apps and KaeruCommon) where it sits in its
  own window/view; it embeds into Launcher3's view hierarchy through a `ComposeView` host.

### 3. Home and gestures

- One home page. Launcher3's workspace is limited to a single screen; adding pages is disabled.
- Swipe routing on the home page (owned by `kaeru-home`):
  - right → all-apps drawer from the left
  - left → Kaeru panel from the right
  - up → terminal from the bottom
  - down → notification shade (`StatusBarManager.expandNotificationsPanel`)
- These replace Launcher3's default "swipe up = all apps" on home. The system home gesture
  (swipe up from the bottom edge) and back are untouched; they stay with the forked Quickstep code.
- The drawer reuses Launcher3's all-apps list for now (A–Z, search), restyled and re-anchored to
  slide from the left.
- Back or the opposite swipe closes any panel.
- Widgets on the home page work through the forked Launcher3 widget host (long-press → Widgets).
  *(Builder-check call: not discussed, kept because Nova users expect it and it's free in the fork.)*

### 4. Kaeru panel (swipe left)

Top to bottom (mockup v3):
- **Status**: Kali / BlackArch / Alpine chroot state, security posture, Tor on/off. Read from
  RyuHeart through the bridge (section 6) when the panel opens, refreshed every few seconds while
  it's open. No polling while it's closed.
- **Kaeru suite**: RyuHeart, OSINT, Recon, Dolphy, Files, Privacy Audit, Keyboard settings,
  Security Center. Launched as normal apps.
- **Role boards**: Red, Blue, DarkTor, RF, Lab → bridge `role:<ROLE>`.
- **Shortcuts**: defaults are Kali, BlackArch and Alpine shells. The user can add RyuHeart
  favorites (from `FavoritesProvider`), posture switches (`osmode:<id>`), Tor toggle, lockdown,
  or any app. Long-press to reorder or remove.
- **Burn**: red tile at the bottom. **Hold only**, about 1.5 s with a filling ring and a haptic
  tick at the start and on fire. Releasing early cancels. No dialog, no countdown. On fire it
  sends bridge action `burn` and shows RyuHeart's result message as a toast.

### 5. Terminal (swipe up)

T-UI-style command line in Kaeru colours, monospace, keyboard opens immediately (KaeruKeyboard
picks terminal mode automatically if the field is marked as a terminal field).

- Top: status header (same data as the panel's Status, one line each).
- Middle: scrolling log of recent commands and their results, kept in memory only (cleared on
  screen off and on Burn).
- Above the prompt: suggestion chips (fuzzy app matches, aliases, commands).
- Commands (first version):
  - `<app name>`: fuzzy-launch an app (enter picks the top match).
  - `alias <name>=<target>`, `unalias <name>`, `aliases`
  - `ryu shell [kali|blackarch|alpine]`, `ryu role <ROLE>`, `ryu mode <id>`, `ryu fav <title>`
  - `ryu status`
  - `burn`: types the word, then requires the same hold on a Burn button shown in the log; the
    text command alone never burns.
  - `settings`, `wifi`, `bt`, `torch` (open the matching settings panel or toggle the torch)
  - `clear`, `help`
- Aliases and settings are stored in launcher-private storage. History is never written to disk.

### 6. RyuHeart bridge changes (small RyuHeart change)

- Move `BridgeAction` out of `kaeru-keyboard-core` into a shared `kaeru-bridge-core` library in
  `apps/KaeruCommon`, and extend it with `shell:<chroot>`, `fav:<id>`, `tool:<name>` (opens
  RyuHeart's tool browser searched for `name`; name restricted to `[a-z0-9._+-]`) and `burn`.
  *(Plan-time additions: `shell:<chroot>` so `ryu shell kali` picks the chroot; `fav:<id>`
  because RyuHeart's favorite intents need its private token.)*
- `burn` calls the same shared path as `AppModel.burnDarkSession()` / Security Settings (the
  trace wiper plus `kaeru-mode burn`), with no extra dialog. The hold in the launcher is the
  confirmation. Only accepted from callers holding `KAERU_BRIDGE`.
- New read-only `StatusProvider` (`org.froggerpro.ryuheart.status`, `readPermission` =
  `KAERU_BRIDGE`) returning `chroot, state` rows and `posture`, `tor` values. No write path.
- Rename `KeyboardBridgeActivity` → `KaeruBridgeActivity` (keep the old name as an
  `activity-alias` so KaeruKeyboard keeps working), since it now serves two apps.
- Keyguard: bridge actions already dismiss the keyguard first; keep that. `burn` is the
  exception: it is never reachable while locked from the launcher anyway (section 7), so the
  bridge refuses `burn` while the keyguard is locked rather than prompting.

### 7. Lock screen

- The launcher isn't shown over the keyguard, so the panels and terminal aren't reachable while
  locked. When the screen turns off (`ACTION_SCREEN_OFF`), close any open panel or terminal and
  clear the terminal log.

### 8. Customisation (Nova-style)

First version:
- Grid size (columns × rows) and dock size, icon size, label on/off.
- Icon packs (standard ADW/Nova icon-pack intent `org.adw.launcher.THEMES`), icon shape.
- Drawer: hide apps, sort A–Z / most used, drawer folders.
- Home: clock style on/off, double-tap action (lock screen / open terminal / none).
- Settings live in `kaeru-settings`, reached by long-pressing home → "Kaeru Launcher settings".

Later: per-app icon override, home gestures (two-finger swipe etc.), backup/restore of layout.

### 9. Look

- KaeruColors throughout, dark only. Drop the Monet/wallpaper colour extraction from the fork.
- Monospace (JetBrains Mono, or the font RyuHeart's terminal already uses) for the terminal and
  status; the system font elsewhere.

## Replacement roadmap (after this project)

Each step replaces one adapter behind `kaeru-api` with Kaeru code, then deletes the forked code
it no longer needs:
1. App catalog and icons (own app list + icon cache).
2. Home grid and dock (own layout engine + storage, migrate the Launcher3 DB once).
3. All-apps drawer.
4. Widgets host.
5. Recents UI.
6. Gestures and app transitions (`TouchInteractionService` and remote animations): the largest
   step; the last before `launcher3/` can be deleted.

## Left to the builder

- Exact Soong module renames and which Launcher3 test/tapl/Go modules to drop from the fork.
- How to register the default HOME role holder if one is needed beyond being the only HOME app.
- Where the `// KAERU:` hooks go in `Launcher.java`/`Workspace` for one-page mode and swipe
  routing, keeping them as few as possible.
- The "no `com.android.launcher3` imports in Kaeru modules" check script.
- Torch and Wi-Fi/Bluetooth command implementations (settings panels vs direct toggles).

## Verification (owner runs the build)

- `m KaeruLauncher` builds; `brunch FroggerPro user` image has no `Launcher3QuickStep`,
  `Launcher3Overlay` or `FroggerLauncherOverlay` (`adb shell pm list packages | grep -i launcher`).
- `adb shell cmd role get-role-holders android.app.role.HOME` → `org.froggerpro.launcher`.
- `adb shell dumpsys activity service TouchInteractionService` / SystemUI shows the overview
  proxy connected to KaeruLauncher.
- Manual: gesture nav (home, recents, quick switch, back, split screen), 3-button nav recents,
  app open/close animations.
- Manual: each swipe opens the right panel; Burn fires only after a full hold and not on tap or
  short press; Burn and panels are unreachable while locked; terminal log is empty after screen off.
- From a test app signed with a different key: bridge `burn`, `tool:`, and `StatusProvider`
  queries are refused.
