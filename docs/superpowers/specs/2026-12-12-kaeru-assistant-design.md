# Kaeru Assistant: design

Approved in conversation 2026-12-12. Replaces the idea of using the third-party Buddy app.

## Intent

Ryū KaeruOS gets its own on-phone AI assistant app. It does real work on the phone (tools in
the chroots, package installs, ROM and system tasks), but on a security-focused phone the user must
always see and decide how far it can reach. The admin level is a visible property of every
conversation, enforced by how commands are started, never by what the model is told.

## Goals

- **The app.** A ROM app, Kaeru Assistant (`apps/KaeruAssistant`, Kotlin/Compose, KaeruCommon theme
  and widgets), with a chat screen.
- **Four admin levels per conversation**, shown at all times:
  1. **Observer**: reads phone status, logs and files in Download, and answers. Runs no commands.
  2. **Operator**: runs tools as an unprivileged user inside a chroot. No package installs, no phone
     access.
  3. **Chroot admin**: root inside a chroot through `kaeru-chroot-exec` (capabilities dropped).
     Installs packages and runs network tools, but cannot escape to the phone.
  4. **Phone admin**: full root. Off by default. The user approves every command on a card, one
     action at a time, and the level expires.
- **Raising a level** takes a tap plus the screen lock (BiometricPrompt with device credential).
  Lowering it is one tap.
- **Activity log.** Everything the assistant runs or reads is logged in the app, where the user can
  read it.
- **Engine.** Claude Code is the first engine, running in a dedicated chroot user.

## Non-goals

- Other engines (local llama.cpp, other CLIs) in the first version. The engine boundary should allow
  them later.
- Driving other apps' UI (accessibility, taps). Buddy does that; Kaeru Assistant doesn't.
- Being reachable from outside the phone.

## Anti-goals (failure even if it works)

- **No escalation by itself.** The assistant must never reach a higher level on its own: through
  the model, a prompt injection in a page or file it read, or a file it can write at a lower level.
- **No standing grant.** Phone admin never becomes a silent standing grant.
- **No secret leaks.** The user's secrets (vault passphrases, keys) never pass through the model.

## Constraints (from the project)

- Root comes from KernelSU, granted per app. The assistant gets one grant and uses it only as its
  level allows.
- The chroots are hardened: `kaeru-chroot-exec` drops escape capabilities; `-P` is full root. The
  minimal `/dev` and read-only `/sys` and `/proc/sys` apply. Storage is Download-only by default.
- Termux, Buddy and the like are not part of the ROM. The assistant ships in the ROM like RyuHeart
  and is signed with the ROM key.
- RyuHeart is the core app. The assistant reuses RyuHeart's chroot scripts and must not duplicate
  chroot management. RyuHeart keeps mounting, setup and the GUI.

## Approaches

- **A. Claude Code CLI in a chroot user, the app as front end (picked).** The app starts
  `claude -p --output-format stream-json` inside a chroot at the conversation's level and renders the
  stream. Claude Code's own permission prompts come back to the app as approval cards
  (`--permission-prompt-tool`, an MCP tool served by the app). This reuses a mature agent, the user's
  existing Claude login, and the chroot isolation already built.
- **B. The app calls the Anthropic API directly** with its own tool loop in Kotlin. This gives full
  control and needs no chroot, but means rebuilding an agent, file editing and permissions from
  scratch, and it needs an API key rather than the user's Claude subscription. Dropped for now.
- **C. On-device local model** (llama.cpp). Private and offline, but too weak today for multi-step
  admin work. Kept as a later engine for the Observer level.

## Decided design

### Enforcement: the level decides how the engine process is started

| Level | Engine process | Commands it can run |
|---|---|---|
| Observer | Chroot user `kaeru-ai`, Claude Code with built-in tools disabled. Only the app's read-only MCP tools are allowed: phone status, log excerpts, Download listing and read. | none |
| Operator | `kaeru-ai` (uid ≥ 10000 in the chroot), `no_new_privs` set | Bash and file tools as that user |
| Chroot admin | Chroot root via `kaeru-chroot-exec` (no `-P`) | Root in the chroot, capabilities dropped |
| Phone admin | Same as chroot admin, plus the app's `phone_shell` MCP tool | `phone_shell` requests are run by the app through su on the phone, only after an approval card for that exact command, with a timeout |

- **Dropping to a user.** `kaeru-chroot-exec` gains `-U uid:gid`: setgroups, setgid, setuid and
  `PR_SET_NO_NEW_PRIVS`, done by the ROM helper rather than the chroot's own `su` or `setpriv`.
- **No writable path upward.** Binaries and config used at a level must not be writable at any lower
  level:
  - Claude Code is installed root-owned (e.g. `/opt/kaeru-ai/`) and run by every level.
  - Each level has its own HOME, so an Operator session cannot plant config (hooks, MCP servers,
    settings) that a Chroot admin session would load.
  - Credentials are copied into each HOME by the app, or shared read-only.
- **Phone access.** The engine never gets a phone shell directly. Phone admin is only the
  app-mediated `phone_shell` tool. The level expires (default 15 minutes) back to Chroot admin.

### Approvals and elevation

- **Raising the level.** It is per conversation and needs BiometricPrompt (device credential
  allowed). Lowering it is immediate.
- **Approval cards.** Claude Code's permission prompts and every `phone_shell` request appear as
  cards: the exact command, the level, Approve / Deny. Phone admin cards cover one command each.
- **Untrusted context.** Text from tool results, files and web pages is shown as data. A card
  always quotes what will actually run.

### App

- **Conversations list.** Each conversation shows its level badge, colour-coded by level.
- **Chat screen.** Streamed replies, tool calls collapsed with their output, approval cards, and the
  level chip at the top (tap to change).
- **Activity log screen.** Per conversation: time, level, command or file, result code. Kept in
  app-private storage and exportable to Download.
- **Settings.**
  - Engine chroot (BlackArch by default).
  - Claude login status, with Sign in running the Claude Code login flow in a terminal-like view.
  - Default level (Observer).
  - Phone admin timeout.
  - Engine install and update.
- **Root grant.** The app needs KernelSU root (for su to the chroot scripts).

### Engine setup

Engine setup is an Install engine button in Settings. It creates the `kaeru-ai` user and the
per-level HOMEs in the chosen chroot, installs Claude Code root-owned with Anthropic's installer, and
verifies the binary.

## Left to the builder

- **MCP transport.** Between the engine in the chroot and the app: a unix socket in a root-only
  directory bound into the chroot, with an HTTP endpoint on 127.0.0.1 and a per-session token as
  the alternative. Pick one and document it.
- **Credential sharing** across per-level HOMEs.
- **Exact read-only tools** for the Observer level.
- **Log retention.**
- **Error and empty states.**
- **Updating Claude Code** (root-owned, so the app runs the update at Chroot admin with a card).
