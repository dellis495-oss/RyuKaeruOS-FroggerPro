// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Hardware Security Button Daemon (/system_ext/bin/kaeru-button).
//
// Listens directly on Nothing Phone (4a) Pro's unmapped hardware side button
// (`ai_button` on `gpio-keys`, tlmm 34, Linux EV_KEY scancode 250, wakeup-capable).
//
// Gestures (all configurable via /data/local/kaeru/button.conf):
//   - Short press (unlocked by default): cycle kaeru-mode posture (ops -> hardened -> dark -> ops)
//                                        with tactile haptic + Glyph Matrix cue.
//   - Double press (works locked too):   Dark mode + Tor guard + Lock + USB data lockdown
//                                        with double-pulse haptic + Glyph Matrix cue.
//   - Long hold (4s default, works locked): escalating haptic + Glyph `warn` tick every 1s;
//                                           release before threshold cancels cleanly; holding
//                                           through threshold fires Hardware Panic / Burn.
//   - 5x rapid press (works locked):     immediate Hardware Panic / Burn.
//
// Usage (as root):
//   kaeru-button daemon
//   kaeru-button status
//   kaeru-button set <enabled|hold-ms|rapid-burn|burn-reboot|short-when-locked|cycle> <value>
//   kaeru-button test-haptic

#include <android/log.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <poll.h>
#include <signal.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#include <sstream>
#include <string>
#include <vector>

namespace {

constexpr int kTargetKeyCode = 250; // KEY_AI (ai_button in tuna-pmic-overlay.dtsi)
constexpr const char* kStateDir = "/data/local/kaeru";
constexpr const char* kConfPath = "/data/local/kaeru/button.conf";
constexpr const char* kModePath = "/data/local/kaeru/mode";
constexpr const char* kPidPath = "/data/local/kaeru/button.pid";
constexpr const char* kSavedUsbPath = "/data/local/kaeru/usb.saved";

constexpr int64_t kMultiTapGapMs = 450;
constexpr int64_t kRapidWindowMs = 2400;
constexpr int64_t kHoldArmStartMs = 1000;
constexpr int64_t kHoldTickStepMs = 1000;
constexpr int64_t kActionCooldownMs = 600;
constexpr int64_t kAwakeMarginMs = 3000;
constexpr int64_t kBurnAwakeMs = 90000;

volatile sig_atomic_t g_stop = 0;

void HandleSignal(int) {
    g_stop = 1;
}

struct ButtonConfig {
    bool enabled = true;
    int hold_ms = 4000;
    bool rapid_burn = true;
    bool burn_reboot = false;
    bool short_when_locked = false;
    std::vector<std::string> cycle = {"ops", "hardened", "dark"};
};

int64_t NowMs() {
    struct timespec ts {};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000LL + ts.tv_nsec / 1000000LL;
}

void Log(const char* fmt, ...) __attribute__((format(printf, 1, 2)));
void Log(const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    va_list ap_logcat;
    va_copy(ap_logcat, ap);
    __android_log_vprint(ANDROID_LOG_INFO, "kaeru-button", fmt, ap_logcat);
    va_end(ap_logcat);
    fprintf(stderr, "[kaeru-button] ");
    vfprintf(stderr, fmt, ap);
    fprintf(stderr, "\n");
    fflush(stderr);
    va_end(ap);
}

std::string Trim(const std::string& s) {
    size_t b = s.find_first_not_of(" \t\r\n");
    if (b == std::string::npos) return "";
    size_t e = s.find_last_not_of(" \t\r\n");
    return s.substr(b, e - b + 1);
}

std::string ReadSmallFile(const char* path) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return "";
    char buf[256];
    ssize_t n = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0) return "";
    buf[n] = '\0';
    return Trim(std::string(buf));
}

bool ValidMode(const std::string& m) {
    return m == "ops" || m == "hardened" || m == "dark" || m == "lab" || m == "rf";
}

ButtonConfig LoadConfig() {
    ButtonConfig cfg;
    FILE* f = fopen(kConfPath, "re");
    if (!f) return cfg;

    char line[512];
    while (fgets(line, sizeof(line), f)) {
        std::string s = Trim(line);
        if (s.empty() || s[0] == '#') continue;
        size_t eq = s.find('=');
        if (eq == std::string::npos) continue;
        std::string k = Trim(s.substr(0, eq));
        std::string v = Trim(s.substr(eq + 1));

        if (k == "ENABLED") {
            cfg.enabled = (v != "0" && v != "false" && v != "off");
        } else if (k == "HOLD_MS") {
            int val = atoi(v.c_str());
            if (val >= 2000 && val <= 10000) cfg.hold_ms = val;
        } else if (k == "RAPID_BURN") {
            cfg.rapid_burn = (v != "0" && v != "false" && v != "off");
        } else if (k == "BURN_REBOOT") {
            cfg.burn_reboot = (v == "1" || v == "true" || v == "on");
        } else if (k == "SHORT_WHEN_LOCKED") {
            cfg.short_when_locked = (v == "1" || v == "true" || v == "on");
        } else if (k == "MODE_CYCLE") {
            std::vector<std::string> modes;
            std::istringstream iss(v);
            std::string tok;
            while (iss >> tok) {
                if (ValidMode(tok)) modes.push_back(tok);
            }
            if (!modes.empty()) cfg.cycle = std::move(modes);
        }
    }
    fclose(f);
    return cfg;
}

bool SaveConfig(const ButtonConfig& cfg) {
    mkdir(kStateDir, 0700);
    chmod(kStateDir, 0700);
    std::string tmp = std::string(kConfPath) + ".tmp";
    FILE* f = fopen(tmp.c_str(), "we");
    if (!f) return false;
    fprintf(f, "# Ryū KaeruOS Hardware Security Button configuration\n");
    fprintf(f, "ENABLED=%d\n", cfg.enabled ? 1 : 0);
    fprintf(f, "HOLD_MS=%d\n", cfg.hold_ms);
    fprintf(f, "RAPID_BURN=%d\n", cfg.rapid_burn ? 1 : 0);
    fprintf(f, "BURN_REBOOT=%d\n", cfg.burn_reboot ? 1 : 0);
    fprintf(f, "SHORT_WHEN_LOCKED=%d\n", cfg.short_when_locked ? 1 : 0);
    fprintf(f, "MODE_CYCLE=");
    for (size_t i = 0; i < cfg.cycle.size(); ++i) {
        fprintf(f, "%s%s", i ? " " : "", cfg.cycle[i].c_str());
    }
    fprintf(f, "\n");
    fflush(f);
    fsync(fileno(f));
    fclose(f);
    chmod(tmp.c_str(), 0600);
    return rename(tmp.c_str(), kConfPath) == 0;
}

// Spawn a command asynchronously (double-fork to avoid zombies) so slow binder/am
// calls never stall evdev polling during rapid taps or long-hold countdowns.
void SpawnDetached(const std::vector<std::string>& argv) {
    pid_t pid = fork();
    if (pid < 0) return;
    if (pid == 0) {
        pid_t pid2 = fork();
        if (pid2 == 0) {
            int devnull = open("/dev/null", O_RDWR);
            if (devnull >= 0) {
                dup2(devnull, STDIN_FILENO);
                dup2(devnull, STDOUT_FILENO);
                dup2(devnull, STDERR_FILENO);
                if (devnull > 2) close(devnull);
            }
            std::vector<char*> cargs;
            cargs.reserve(argv.size() + 1);
            for (const auto& a : argv) cargs.push_back(const_cast<char*>(a.c_str()));
            cargs.push_back(nullptr);
            execv(cargs[0], cargs.data());
            _exit(127);
        }
        _exit(0);
    }
    waitpid(pid, nullptr, 0);
}

// Run a shell command synchronously via /system/bin/sh -c.
int RunShellSync(const std::string& cmd) {
    pid_t pid = fork();
    if (pid < 0) return -1;
    if (pid == 0) {
        int devnull = open("/dev/null", O_RDWR);
        if (devnull >= 0) {
            dup2(devnull, STDIN_FILENO);
            if (devnull > 2) close(devnull);
        }
        execl("/system/bin/sh", "sh", "-c", cmd.c_str(), static_cast<char*>(nullptr));
        _exit(127);
    }
    int status = 0;
    waitpid(pid, &status, 0);
    return WIFEXITED(status) ? WEXITSTATUS(status) : -1;
}

void HapticOneShot(int ms, int amplitude) {
    SpawnDetached({
        "/system/bin/cmd", "vibrator_manager", "synced", "-f",
        "oneshot", "-a", std::to_string(ms), std::to_string(amplitude),
    });
}

void HapticWaveform(const std::vector<int>& durations_ms, const std::vector<int>& amplitudes) {
    if (durations_ms.size() != amplitudes.size() || durations_ms.empty()) return;
    std::vector<std::string> args = {
        "/system/bin/cmd", "vibrator_manager", "synced", "-f", "waveform", "-a",
    };
    for (size_t i = 0; i < durations_ms.size(); ++i) {
        args.push_back(std::to_string(durations_ms[i]));
        args.push_back(std::to_string(amplitudes[i]));
    }
    SpawnDetached(args);
}

void GlyphCue(const std::string& cue) {
    SpawnDetached({"/system/bin/sh", "/system_ext/bin/kaeru-glyph", "cue", cue});
}

void NotifyHud(const std::string& title, const std::string& body) {
    SpawnDetached({
        "/system/bin/cmd", "notification", "post",
        "-t", title, "kaeru_button_hud", body,
    });
}

bool IsDeviceLocked() {
    FILE* p = popen("/system/bin/dumpsys trust 2>/dev/null", "re");
    if (p) {
        char buf[512];
        while (fgets(buf, sizeof(buf), p)) {
            // Every user is listed; only the one on screen counts.
            if (!strstr(buf, "(current)")) continue;
            if (strstr(buf, "deviceLocked=1")) {
                pclose(p);
                return true;
            }
            if (strstr(buf, "deviceLocked=0")) {
                pclose(p);
                return false;
            }
        }
        pclose(p);
    }
    FILE* wp = popen("/system/bin/dumpsys window policy 2>/dev/null", "re");
    if (wp) {
        char buf[512];
        while (fgets(buf, sizeof(buf), wp)) {
            if (strstr(buf, "showing=true") || strstr(buf, "isKeyguardLocked=true") ||
                strstr(buf, "mShowingLockscreen=true")) {
                pclose(wp);
                return true;
            }
        }
        pclose(wp);
    }
    return false;
}

void ActionShortPress(const ButtonConfig& cfg) {
    if (!cfg.short_when_locked && IsDeviceLocked()) {
        Log("Short press ignored while device is locked (pocket guard).");
        return;
    }

    std::string cur = ReadSmallFile(kModePath);
    if (cur.empty()) cur = "ops";

    std::string next = cfg.cycle.front();
    for (size_t i = 0; i < cfg.cycle.size(); ++i) {
        if (cfg.cycle[i] == cur) {
            next = cfg.cycle[(i + 1) % cfg.cycle.size()];
            break;
        }
    }

    Log("Short press: switching mode %s -> %s", cur.c_str(), next.c_str());

    if (next == "ops") {
        HapticOneShot(35, 160);
    } else if (next == "hardened") {
        HapticWaveform({45, 70, 45}, {200, 0, 200});
    } else if (next == "dark") {
        HapticOneShot(110, 240);
    } else {
        HapticWaveform({35, 55, 35, 55, 35}, {180, 0, 180, 0, 180});
    }

    // kaeru-mode set <next> emits its own kaeru-glyph cue for the target mode.
    NotifyHud("Ryū KaeruOS", "Security posture → " + next);
    SpawnDetached({"/system/bin/sh", "/system_ext/bin/kaeru-mode", "set", next});
}

void ActionDoublePressLockdown() {
    Log("Double press: DARK + Tor guard + USB lockdown + Lock");
    HapticWaveform({75, 70, 75}, {230, 0, 255});
    GlyphCue("dark");
    NotifyHud("Ryū KaeruOS Lockdown", "Dark + Tor Guard + USB Data Lockdown");

    // Run as a single detached script so the whole lockdown completes atomically
    // without blocking the evdev loop (e.g. if the user immediately follows up with Burn).
    std::string script =
        "/system_ext/bin/kaeru-mode set dark >/dev/null 2>&1 || true; "
        "/system_ext/bin/kaeru-mode tor-guard on >/dev/null 2>&1 || true; "
        "/system_ext/bin/kaeru-bfu usb-lockdown on >/dev/null 2>&1 || true; "
        "cur=$(getprop sys.usb.config 2>/dev/null); "
        "if [ -n \"$cur\" ] && [ \"$cur\" != \"none\" ]; then "
        "  mkdir -p " + std::string(kStateDir) + "; "
        "  echo \"$cur\" > " + std::string(kSavedUsbPath) + "; "
        "  chmod 600 " + std::string(kSavedUsbPath) + " 2>/dev/null || true; "
        "  setprop sys.usb.config none 2>/dev/null || true; "
        "  svc usb setFunctions none 2>/dev/null || true; "
        "fi; "
        "cmd usb enable-usb-data false 2>/dev/null || true; "
        "input keyevent 223 2>/dev/null || input keyevent 26 2>/dev/null || true";
    SpawnDetached({"/system/bin/sh", "-c", script});
}

// Keeps the phone awake for |ms|, then lets go by itself. With the screen off the phone may
// otherwise sleep in the middle of a hold, which stops the countdown.
void StayAwake(int64_t ms) {
    int fd = open("/sys/power/wake_lock", O_WRONLY | O_CLOEXEC);
    if (fd < 0) return;
    std::string line = "kaeru_button " + std::to_string(ms * 1000000LL);
    if (write(fd, line.c_str(), line.size()) < 0) Log("wake_lock failed: %s", strerror(errno));
    close(fd);
}

void ActionPanicBurn(const ButtonConfig& cfg, const char* trigger) {
    StayAwake(kBurnAwakeMs);  // until kaeru-burn holds its own lock
    Log("HARDWARE PANIC / BURN triggered by %s!", trigger);
    HapticWaveform({180, 60, 180, 60, 350}, {255, 0, 255, 0, 255});
    GlyphCue("burn");

    std::string script =
        "/system_ext/bin/kaeru-bfu usb-lockdown on >/dev/null 2>&1 || true; "
        "setprop sys.usb.config none 2>/dev/null || true; "
        "svc usb setFunctions none 2>/dev/null || true; "
        "cmd usb enable-usb-data false 2>/dev/null || true; "
        "/system_ext/bin/kaeru-mode burn >/dev/null 2>&1 || true";
    if (cfg.burn_reboot) {
        script += "; sync; setprop sys.powerctl reboot,kaeru_burn 2>/dev/null || reboot";
    }
    SpawnDetached({"/system/bin/sh", "-c", script});
}

static bool TestBit(const uint8_t* bits, int bit) {
    return (bits[bit / 8] & (1U << (bit % 8))) != 0;
}

// Find the /dev/input/eventX device advertising EV_KEY kTargetKeyCode (250).
std::string FindButtonDevice(std::string* out_name = nullptr) {
    DIR* dir = opendir("/dev/input");
    if (!dir) return "";

    std::string fallback_path;
    std::string fallback_name;

    struct dirent* ent;
    while ((ent = readdir(dir)) != nullptr) {
        if (strncmp(ent->d_name, "event", 5) != 0) continue;
        std::string path = std::string("/dev/input/") + ent->d_name;
        int fd = open(path.c_str(), O_RDONLY | O_NONBLOCK | O_CLOEXEC);
        if (fd < 0) continue;

        uint8_t ev_bits[(EV_MAX + 7) / 8] = {};
        uint8_t key_bits[(KEY_MAX + 7) / 8] = {};
        char name[128] = {};

        bool has_key = (ioctl(fd, EVIOCGBIT(0, sizeof(ev_bits)), ev_bits) >= 0) &&
                       TestBit(ev_bits, EV_KEY) &&
                       (ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(key_bits)), key_bits) >= 0) &&
                       TestBit(key_bits, kTargetKeyCode);
        if (has_key) {
            if (ioctl(fd, EVIOCGNAME(sizeof(name) - 1), name) < 0) {
                snprintf(name, sizeof(name), "unknown");
            }
            close(fd);
            if (strstr(name, "gpio") != nullptr) {
                closedir(dir);
                if (out_name) *out_name = name;
                return path;
            }
            if (fallback_path.empty()) {
                fallback_path = path;
                fallback_name = name;
            }
            continue;
        }
        close(fd);
    }
    closedir(dir);
    if (out_name) *out_name = fallback_name;
    return fallback_path;
}

int RunDaemon() {
    signal(SIGTERM, HandleSignal);
    signal(SIGINT, HandleSignal);
    signal(SIGHUP, SIG_IGN);

    mkdir(kStateDir, 0700);
    if (FILE* pf = fopen(kPidPath, "we")) {
        fprintf(pf, "%d\n", getpid());
        fclose(pf);
        chmod(kPidPath, 0600);
    }

    int fd = -1;
    std::string dev_path;
    std::string dev_name;

    while (!g_stop) {
        if (fd < 0) {
            dev_path = FindButtonDevice(&dev_name);
            if (dev_path.empty()) {
                sleep(2);
                continue;
            }
            fd = open(dev_path.c_str(), O_RDONLY | O_NONBLOCK | O_CLOEXEC);
            if (fd < 0) {
                Log("open(%s) failed: %s", dev_path.c_str(), strerror(errno));
                sleep(2);
                continue;
            }
            Log("Listening on %s (%s) for EV_KEY %d", dev_path.c_str(), dev_name.c_str(), kTargetKeyCode);
        }

        // Gesture state machine
        bool pressed = false;
        int64_t press_start_ms = 0;
        int hold_ticks_emitted = 0;
        bool hold_fired = false;

        int tap_count = 0;
        int64_t first_tap_ms = 0;
        int64_t last_release_ms = 0;
        int64_t cooldown_until_ms = 0;

        while (!g_stop && fd >= 0) {
            int64_t now = NowMs();
            ButtonConfig cfg = LoadConfig();
            int timeout_ms = -1;

            if (pressed && !hold_fired && cfg.enabled) {
                int64_t elapsed = now - press_start_ms;
                int64_t next_tick_ms = kHoldArmStartMs + static_cast<int64_t>(hold_ticks_emitted) * kHoldTickStepMs;
                int64_t target_ms = (next_tick_ms < cfg.hold_ms) ? next_tick_ms : cfg.hold_ms;
                int64_t rem = target_ms - elapsed;
                timeout_ms = (rem <= 0) ? 0 : static_cast<int>(rem);
            } else if (!pressed && tap_count > 0) {
                int64_t rem = (last_release_ms + kMultiTapGapMs) - now;
                timeout_ms = (rem <= 0) ? 0 : static_cast<int>(rem);
            }

            struct pollfd pfd {};
            pfd.fd = fd;
            pfd.events = POLLIN;
            int pr = poll(&pfd, 1, timeout_ms);
            if (pr < 0) {
                if (errno == EINTR) continue;
                Log("poll failed: %s", strerror(errno));
                close(fd);
                fd = -1;
                break;
            }

            now = NowMs();
            cfg = LoadConfig();

            // 1. Handle hold countdown ticks / burn trigger while held.
            if (pressed && !hold_fired && cfg.enabled) {
                int64_t elapsed = now - press_start_ms;
                if (elapsed >= cfg.hold_ms) {
                    hold_fired = true;
                    tap_count = 0;
                    cooldown_until_ms = now + 2000;
                    ActionPanicBurn(cfg, "long-hold");
                } else {
                    int64_t next_tick_ms = kHoldArmStartMs + static_cast<int64_t>(hold_ticks_emitted) * kHoldTickStepMs;
                    if (elapsed >= next_tick_ms) {
                        hold_ticks_emitted++;
                        int ms = 70 + hold_ticks_emitted * 35;
                        int amp = 130 + hold_ticks_emitted * 40;
                        if (amp > 255) amp = 255;
                        Log("Long-hold burn countdown: %d/%d s (release to cancel)",
                            hold_ticks_emitted, cfg.hold_ms / 1000);
                        HapticOneShot(ms, amp);
                        GlyphCue("warn");
                    }
                }
            }

            // 2. Finalize pending single/double tap when inter-tap gap expires.
            if (!pressed && tap_count > 0 && now >= last_release_ms + kMultiTapGapMs) {
                int finalized = tap_count;
                tap_count = 0;
                if (cfg.enabled && now >= cooldown_until_ms) {
                    cooldown_until_ms = now + kActionCooldownMs;
                    if (finalized == 1) {
                        ActionShortPress(cfg);
                    } else if (finalized == 2) {
                        ActionDoublePressLockdown();
                    } else {
                        Log("Ignored %d-tap sequence (use 1=mode, 2=dark+lock, 5=burn).", finalized);
                    }
                }
            }

            if (pr == 0) continue;

            if (pfd.revents & (POLLERR | POLLHUP | POLLNVAL)) {
                Log("evdev hangup on %s; reopening...", dev_path.c_str());
                close(fd);
                fd = -1;
                break;
            }

            struct input_event ev {};
            ssize_t r;
            while ((r = read(fd, &ev, sizeof(ev))) == static_cast<ssize_t>(sizeof(ev))) {
                if (ev.type != EV_KEY || ev.code != kTargetKeyCode) continue;
                now = NowMs();

                if (ev.value == 1) { // Key down
                    StayAwake(cfg.hold_ms + kAwakeMarginMs);
                    pressed = true;
                    press_start_ms = now;
                    hold_ticks_emitted = 0;
                    hold_fired = false;
                } else if (ev.value == 0) { // Key up
                    if (!pressed) continue;
                    pressed = false;
                    int64_t held_ms = now - press_start_ms;

                    if (hold_fired) {
                        hold_fired = false;
                        tap_count = 0;
                        continue;
                    }

                    // Released after arming started (>= 1s) but before burn threshold: cancel cleanly.
                    if (hold_ticks_emitted > 0) {
                        Log("Long-hold burn cancelled at %lld ms.", static_cast<long long>(held_ms));
                        HapticWaveform({25, 45, 25}, {120, 0, 120});
                        GlyphCue("clear");
                        tap_count = 0;
                        hold_ticks_emitted = 0;
                        continue;
                    }

                    if (!cfg.enabled || now < cooldown_until_ms) continue;

                    // Short tap (< 1s): accumulate multi-tap / 5x rapid burn sequence.
                    if (tap_count == 0 || (now - first_tap_ms) > kRapidWindowMs) {
                        tap_count = 1;
                        first_tap_ms = now;
                    } else {
                        tap_count++;
                    }
                    last_release_ms = now;

                    if (cfg.rapid_burn) {
                        if (tap_count == 3 || tap_count == 4) {
                            HapticOneShot(20, 150);
                        } else if (tap_count >= 5) {
                            tap_count = 0;
                            cooldown_until_ms = now + 2000;
                            ActionPanicBurn(cfg, "5x-rapid-press");
                        }
                    }
                }
            }
            if (r < 0 && errno != EAGAIN && errno != EINTR) {
                Log("read(%s) error: %s", dev_path.c_str(), strerror(errno));
                close(fd);
                fd = -1;
                break;
            }
        }
    }

    if (fd >= 0) close(fd);
    unlink(kPidPath);
    return 0;
}

int CmdStatus() {
    ButtonConfig cfg = LoadConfig();
    std::string dev_name;
    std::string dev_path = FindButtonDevice(&dev_name);
    std::string pid_str = ReadSmallFile(kPidPath);
    bool running = false;
    if (!pid_str.empty()) {
        int pid = atoi(pid_str.c_str());
        if (pid > 0 && kill(pid, 0) == 0) running = true;
    }

    printf("button_daemon_running=%d\n", running ? 1 : 0);
    printf("button_device=%s\n", dev_path.empty() ? "not_found" : dev_path.c_str());
    printf("button_device_name=%s\n", dev_name.empty() ? "none" : dev_name.c_str());
    printf("button_keycode=%d\n", kTargetKeyCode);
    printf("enabled=%d\n", cfg.enabled ? 1 : 0);
    printf("hold_ms=%d\n", cfg.hold_ms);
    printf("rapid_burn=%d\n", cfg.rapid_burn ? 1 : 0);
    printf("burn_reboot=%d\n", cfg.burn_reboot ? 1 : 0);
    printf("short_when_locked=%d\n", cfg.short_when_locked ? 1 : 0);
    printf("mode_cycle=");
    for (size_t i = 0; i < cfg.cycle.size(); ++i) {
        printf("%s%s", i ? " " : "", cfg.cycle[i].c_str());
    }
    printf("\n");
    return 0;
}

bool ParseBool(const std::string& v, bool* out) {
    if (v == "1" || v == "on" || v == "true") {
        *out = true;
        return true;
    }
    if (v == "0" || v == "off" || v == "false") {
        *out = false;
        return true;
    }
    return false;
}

int CmdSet(int argc, char** argv) {
    if (argc < 4) {
        fprintf(stderr,
                "usage: kaeru-button set <enabled|hold-ms|rapid-burn|burn-reboot|short-when-locked|cycle> <value>\n");
        return 2;
    }
    ButtonConfig cfg = LoadConfig();
    std::string key = argv[2];
    std::string val = argv[3];

    if (key == "enabled") {
        if (!ParseBool(val, &cfg.enabled)) return 2;
    } else if (key == "hold-ms") {
        int ms = atoi(val.c_str());
        if (ms < 2000 || ms > 10000) {
            fprintf(stderr, "hold-ms must be between 2000 and 10000\n");
            return 2;
        }
        cfg.hold_ms = ms;
    } else if (key == "rapid-burn") {
        if (!ParseBool(val, &cfg.rapid_burn)) return 2;
    } else if (key == "burn-reboot") {
        if (!ParseBool(val, &cfg.burn_reboot)) return 2;
    } else if (key == "short-when-locked") {
        if (!ParseBool(val, &cfg.short_when_locked)) return 2;
    } else if (key == "cycle") {
        std::vector<std::string> modes;
        for (int i = 3; i < argc; ++i) {
            std::istringstream iss(argv[i]);
            std::string tok;
            while (iss >> tok) {
                if (!ValidMode(tok)) {
                    fprintf(stderr, "unknown mode '%s'\n", tok.c_str());
                    return 2;
                }
                modes.push_back(tok);
            }
        }
        if (modes.empty()) return 2;
        cfg.cycle = std::move(modes);
    } else {
        fprintf(stderr, "unknown key '%s'\n", key.c_str());
        return 2;
    }

    if (!SaveConfig(cfg)) {
        fprintf(stderr, "failed to write %s\n", kConfPath);
        return 1;
    }
    return CmdStatus();
}

int CmdTestHaptic() {
    Log("Testing short-press click...");
    RunShellSync("cmd vibrator_manager synced -f oneshot -a 40 180");
    usleep(350000);
    Log("Testing double-press lockdown pulse...");
    RunShellSync("cmd vibrator_manager synced -f waveform -a 75 230 70 0 75 255");
    usleep(450000);
    Log("Testing burn warning tick...");
    RunShellSync("cmd vibrator_manager synced -f oneshot -a 140 255");
    return 0;
}

} // namespace

int main(int argc, char** argv) {
    if (getuid() != 0) {
        fprintf(stderr, "[kaeru-button] ERROR: run as root\n");
        return 1;
    }
    std::string cmd = (argc >= 2) ? argv[1] : "status";
    if (cmd == "daemon") return RunDaemon();
    if (cmd == "status") return CmdStatus();
    if (cmd == "set") return CmdSet(argc, argv);
    if (cmd == "test-haptic") return CmdTestHaptic();

    fprintf(stderr,
            "usage: kaeru-button <daemon|status|test-haptic|set <key> <value>>\n");
    return 2;
}
