// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "screens.h"

#include <lvgl.h>
#include <png.h>

#include <algorithm>
#include <fstream>
#include <iterator>
#include <map>

#include "theme.h"

namespace ryu {

using namespace theme;

namespace {

constexpr int kEraseHoldMs = 3000;
constexpr int kSlideHeight = 190;
constexpr int kHandle = 160;
constexpr size_t kTerminalMax = 12000;  // characters kept

std::vector<uint8_t> ReadFile(const std::string& path) {
  std::ifstream in(path, std::ios::binary);
  return { std::istreambuf_iterator<char>(in), {} };
}

lv_obj_t* Box(lv_obj_t* parent, int x, int y, int w, int h, uint32_t fill, int radius = 0) {
  lv_obj_t* o = lv_obj_create(parent);
  lv_obj_set_scrollable(o, false);
  lv_obj_set_clickable(o, false);
  lv_obj_set_pos(o, x, y);
  lv_obj_set_size(o, w, h);
  lv_obj_set_style_bg_color(o, lv_color_hex(fill), 0);
  lv_obj_set_style_bg_opa(o, LV_OPA_COVER, 0);
  lv_obj_set_style_radius(o, radius, 0);
  return o;
}

void Border(lv_obj_t* o, uint32_t color, int width) {
  lv_obj_set_style_border_color(o, lv_color_hex(color), 0);
  lv_obj_set_style_border_width(o, width, 0);
}

void Gradient(lv_obj_t* o, uint32_t top, uint32_t bottom, lv_grad_dir_t dir = LV_GRAD_DIR_VER) {
  lv_obj_set_style_bg_color(o, lv_color_hex(top), 0);
  lv_obj_set_style_bg_grad_color(o, lv_color_hex(bottom), 0);
  lv_obj_set_style_bg_grad_dir(o, dir, 0);
}

lv_obj_t* AccentBar(lv_obj_t* parent, int x, int y, int w, int h, uint32_t color, uint8_t opa = LV_OPA_COVER) {
  lv_obj_t* bar = Box(parent, x, y, w, h, color, h / 2);
  lv_obj_set_style_bg_opa(bar, opa, 0);
  return bar;
}

}  // namespace

struct Screens::Impl {
  struct Ctl {
    std::string name;
    lv_obj_t* obj;
    std::function<void()> action;
    lv_obj_t* handle = nullptr;  // only for the erase slide, as is the hint for key users
    lv_obj_t* hint = nullptr;
  };

  Display* display = nullptr;
  int w = 0, h = 0;
  RecoverySettings settings;
  AppearancePalette pal = PaletteFor(false);
  std::vector<uint8_t> ttf[2], mono_ttf;
  std::map<int, lv_font_t*> mono_fonts;
  std::map<std::pair<bool, int>, lv_font_t*> fonts;
  std::vector<uint8_t> art_pixels;
  lv_image_dsc_t art = {};

  lv_obj_t* scr = nullptr;
  lv_obj_t* battery_pill = nullptr;
  lv_obj_t* battery_dot = nullptr;
  lv_obj_t* battery = nullptr;
  std::string battery_text;
  std::vector<Ctl> ctls;
  size_t focus = 0;
  bool focus_shown = false;
  bool select_down = false;
  bool live = false;
  lv_obj_t* scroller = nullptr;  // set on the text screen: volume scrolls instead of moving
  lv_obj_t* list_body = nullptr; // updated in place by UpdateListBody (e.g. sideload status)
  int drag_start = 0;

  // The progress screen is updated in place.
  std::string progress_title, progress_detail, progress_lines;
  lv_obj_t *bar = nullptr, *percent = nullptr, *lines = nullptr;
  bool bar_unknown = false;

  struct Term {
    std::function<void(const std::string&)> run;
    std::function<void()> stop;
    std::string line, last, text;
    bool shift = false, symbols = false, changed = false;
    int escape = 0;  // inside a colour code: 1 after ESC, 2 after ESC [
    lv_obj_t *box = nullptr, *out = nullptr, *input = nullptr, *keys = nullptr;
    lv_timer_t* timer = nullptr;
    struct TermKey {
      Impl* self;
      std::string name;
      lv_obj_t* obj;
    };
    std::vector<std::unique_ptr<TermKey>> key_list;
  };
  std::unique_ptr<Term> term;

  void EndTerm() {
    if (term == nullptr) return;
    if (term->timer != nullptr) lv_timer_delete(term->timer);
    old_keys = std::move(term->key_list);
    term.reset();
  }

  ~Impl() {
    EndTerm();
    lv_obj_clean(lv_layer_top());
    if (scr != nullptr) {
      lv_obj_t* empty = lv_obj_create(nullptr);
      lv_screen_load(empty);
      lv_obj_delete(scr);
    }
    for (auto& [key, f] : fonts) lv_tiny_ttf_destroy(f);
    for (auto& [size, f] : mono_fonts) lv_tiny_ttf_destroy(f);
  }

  const lv_font_t* Font(int size, bool bold) {
    lv_font_t*& f = fonts[{ bold, size }];
    if (f == nullptr) f = lv_tiny_ttf_create_data(ttf[bold].data(), ttf[bold].size(), size);
    return f == nullptr ? LV_FONT_DEFAULT : f;
  }

  const lv_font_t* Mono(int size) {
    if (mono_ttf.empty()) return Font(size, false);
    lv_font_t*& f = mono_fonts[size];
    if (f == nullptr) f = lv_tiny_ttf_create_data(mono_ttf.data(), mono_ttf.size(), size);
    return f == nullptr ? LV_FONT_DEFAULT : f;
  }

  static lv_point_t Measure(const std::string& s, const lv_font_t* f, int max_w = LV_COORD_MAX) {
    lv_point_t p;
    lv_text_get_size(&p, s.c_str(), f, 0, 0, max_w, LV_TEXT_FLAG_NONE);
    return p;
  }

  // One line, made smaller until it fits, then cut with dots. y is the top of the text.
  lv_obj_t* Line(lv_obj_t* parent, const std::string& text, int size, bool bold, uint32_t color, int x,
                 int y, int max_w) {
    size = ScaleFontSize(size, settings.font_scale);
    while (size > 32 && Measure(text, Font(size, bold)).x > max_w) size -= 2;
    const lv_font_t* f = Font(size, bold);
    const lv_point_t p = Measure(text, f);
    lv_obj_t* l = lv_label_create(parent);
    lv_label_set_text(l, text.c_str());
    lv_obj_set_style_text_font(l, f, 0);
    lv_obj_set_style_text_color(l, lv_color_hex(color), 0);
    lv_obj_set_pos(l, x, y);
    if (p.x > max_w) {
      lv_label_set_long_mode(l, LV_LABEL_LONG_MODE_DOTS);
      lv_obj_set_size(l, max_w, lv_font_get_line_height(f));
    }
    return l;
  }

  // Several lines, cut at max_h. Returns the y below it.
  int Paragraph(lv_obj_t* parent, const std::string& text, int size, bool bold, uint32_t color, int y,
                int max_h) {
    if (text.empty()) return y;
    const int width = w - 2 * kMargin;
    const lv_font_t* f = Font(ScaleFontSize(size, settings.font_scale), bold);
    lv_obj_t* l = lv_label_create(parent);
    lv_label_set_text(l, text.c_str());
    lv_obj_set_style_text_font(l, f, 0);
    lv_obj_set_style_text_color(l, lv_color_hex(color), 0);
    lv_obj_set_pos(l, kMargin, y);
    lv_obj_set_width(l, width);
    int height = Measure(text, f, width).y;
    if (height > max_h) {
      height = max_h / lv_font_get_line_height(f) * lv_font_get_line_height(f);
      lv_label_set_long_mode(l, LV_LABEL_LONG_MODE_DOTS);
      lv_obj_set_height(l, height);
    }
    return y + height;
  }

  void NewScreen() {
    lv_obj_t* old = scr;
    EndTerm();  // the old keys stay until later, but do nothing without it
    scr = lv_obj_create(nullptr);
    lv_obj_set_scrollable(scr, false);
    lv_obj_set_style_bg_color(scr, lv_color_hex(pal.bg), 0);
    lv_obj_set_style_bg_opa(scr, LV_OPA_COVER, 0);
    lv_screen_load(scr);
    // The old screen may be the one whose button is being handled right now.
    if (old != nullptr) lv_obj_delete_async(old);
    // A finger or key still down belongs to the old screen.
    for (lv_indev_t* i = lv_indev_get_next(nullptr); i != nullptr; i = lv_indev_get_next(i)) {
      if (lv_indev_get_state(i) == LV_INDEV_STATE_PRESSED) lv_indev_wait_release(i);
    }
    select_down = false;
    ctls.clear();
    focus = 0;
    focus_shown = false;
    scroller = nullptr;
    list_body = nullptr;
    bar = percent = lines = nullptr;
    live = true;
    battery_pill = Box(scr, 0, 30, 140, 56, pal.card, 28);
    Gradient(battery_pill, pal.card_top, pal.card_bottom);
    Border(battery_pill, pal.edge, pal.border_width);
    battery_dot = Box(battery_pill, 20, 21, 14, 14, pal.accent, 7);
    battery = Line(battery_pill, " ", 34, false, pal.text, 44, 0, w - 2 * kMargin - 64);
    ShowBattery();
  }

  void ShowBattery() {
    if (battery_pill == nullptr || battery == nullptr) return;
    if (battery_text.empty()) {
      lv_obj_set_hidden(battery_pill, true);
      return;
    }
    const bool charging = battery_text.find("charging") != std::string::npos;
    lv_label_set_text(battery, battery_text.c_str());
    lv_obj_set_style_text_color(battery, lv_color_hex(charging ? kEmeraldGlow : kText), 0);
    if (battery_dot != nullptr) {
      lv_obj_set_style_bg_color(battery_dot, lv_color_hex(charging ? kEmeraldGlow : kEmerald), 0);
    }
    const int pw = std::clamp(Measure(battery_text, Font(34, false)).x + 70, 130, w - 2 * kMargin);
    lv_obj_set_size(battery_pill, pw, 56);
    lv_obj_align(battery_pill, LV_ALIGN_TOP_RIGHT, -kMargin, 30);
    lv_obj_align(battery, LV_ALIGN_LEFT_MID, 46, -1);
    lv_obj_set_hidden(battery_pill, false);
  }

  void Answer(const std::function<void()>& action) {
    if (!live) return;
    live = false;
    const std::function<void()> copy = action;  // the action may replace the screen that owns it
    copy();
  }

  Ctl* CtlOf(lv_obj_t* o) {
    for (Ctl& c : ctls)
      if (c.obj == o || c.handle == o) return &c;
    return nullptr;
  }

  // once: pressing it answers for the whole screen. Otherwise it only changes the screen.
  void AddControl(const std::string& name, lv_obj_t* obj, std::function<void()> action, bool once = true) {
    lv_obj_set_clickable(obj, true);
    lv_obj_set_press_lock(obj, false);  // sliding off a button cancels the press
    lv_obj_set_style_outline_color(obj, lv_color_hex(kText), 0);
    lv_obj_set_style_outline_pad(obj, 8, 0);
    lv_obj_set_style_opa(obj, LV_OPA_70, LV_STATE_PRESSED);
    if (once) action = [this, action = std::move(action)] { Answer(action); };
    ctls.push_back({ name, obj, std::move(action) });
    lv_obj_add_event_cb(
        obj,
        [](lv_event_t* e) {
          auto* self = static_cast<Impl*>(lv_event_get_user_data(e));
          Ctl* c = self->CtlOf(static_cast<lv_obj_t*>(lv_event_get_current_target(e)));
          if (c == nullptr || !self->live) return;
          const auto action = c->action;
          action();
        },
        LV_EVENT_CLICKED, this);
  }

  struct ButtonStyle {
    uint32_t fill = kCard, text = kText, border = kEdge;
    int border_width = 2, size = 58;
  };
  static ButtonStyle Main() { return { kEmerald, kOnEmerald, kEmeraldGlow, 2, 68 }; }

  lv_obj_t* Button(lv_obj_t* parent, Rect r, const std::string& name, const std::string& sub,
                   ButtonStyle st, std::function<void()> action, bool once = true, int right = 0) {
    const uint32_t fill = st.fill == kCard ? pal.card : st.fill == kEmerald ? pal.accent : st.fill;
    const uint32_t text = st.text == kText ? pal.text : st.text == kOnEmerald ? pal.on_accent : st.text;
    const uint32_t border = st.border == kEdge ? pal.edge : st.border == kEmeraldGlow ? pal.accent_glow : st.border;
    const int bw = st.border == kEdge ? pal.border_width : st.border_width;
    lv_obj_t* b = Box(parent, r.x, r.y, r.w, r.h, fill, kRadius);
    Border(b, border, bw);
    if (st.fill == kEmerald) {
      Gradient(b, settings.high_contrast ? pal.accent_glow : 0x20D082, settings.high_contrast ? pal.accent : kEmeraldDeep);
      AccentBar(b, 36 - bw, 4, std::max(0, r.w - 72), 4, 0x6FF7BC, LV_OPA_50);
    } else if (st.fill == kCard) {
      Gradient(b, pal.card_top, pal.card_bottom);
      const bool emerald_edge = st.border == kEmerald || st.border == kEmeraldGlow;
      AccentBar(b, 36 - bw, 2, std::max(0, r.w - 72), 3,
                emerald_edge ? pal.accent_glow : 0xFFFFFF, emerald_edge ? LV_OPA_80 : LV_OPA_10);
    }
    const int inner = r.w - 88 - right, x = 44 - bw;
    lv_obj_t* l = Line(b, name, st.size, true, text, x, 0, inner);
    if (sub.empty()) {
      lv_obj_align(l, LV_ALIGN_LEFT_MID, x, 0);
    } else {
      lv_obj_align(l, LV_ALIGN_LEFT_MID, x, -28);
      lv_obj_t* s = Line(b, sub, 38, false, st.fill == kCard ? pal.dim : text, x, 0, inner);
      lv_obj_align(s, LV_ALIGN_LEFT_MID, x, 42);
    }
    AddControl(name, b, std::move(action), once);
    return b;
  }

  void Head(const std::string& title, std::function<void()> back) {
    const int x = back ? kMargin + 128 : kMargin;
    if (back) {
      lv_obj_t* b = Box(scr, 28, 125, kMinTouch, kMinTouch, kCard, kRadius);
      Gradient(b, kCardTop, kCardBottom);
      Border(b, kEdge, 2);
      lv_obj_t* l = Line(b, "‹", 104, true, kEmeraldGlow, 0, 0, kMinTouch);
      lv_obj_align(l, LV_ALIGN_CENTER, -4, -8);
      AddControl("Back", b, std::move(back));
    }
    lv_obj_t* t = Line(scr, title, 84, true, kText, x, 0, w - x - kMargin);
    lv_obj_align(t, LV_ALIGN_LEFT_MID, x, 200 - h / 2);
    AccentBar(scr, kMargin, 290, w - 2 * kMargin, 2, kEdgeSubtle);
    AccentBar(scr, kMargin, 290, 140, 3, kEmerald);
  }

  void Art() {
    if (art_pixels.empty()) return;
    lv_obj_t* i = lv_image_create(scr);
    lv_image_set_src(i, &art);
    lv_obj_set_pos(i, 0, 90);
    lv_obj_move_background(i);
  }

  int Travel(const Ctl& c) { return lv_obj_get_width(c.obj) - lv_obj_get_height(c.obj); }

  static void SetHandle(void* handle, int32_t x) { lv_obj_set_x(static_cast<lv_obj_t*>(handle), x); }

  static int32_t HandleHome() { return (kSlideHeight - kHandle) / 2 - 4; }

  void ReturnHandle(lv_obj_t* handle) {
    lv_anim_delete(handle, SetHandle);
    lv_anim_t a;
    lv_anim_init(&a);
    lv_anim_set_var(&a, handle);
    lv_anim_set_exec_cb(&a, SetHandle);
    lv_anim_set_values(&a, lv_obj_get_x(handle), HandleHome());
    lv_anim_set_duration(&a, 180);
    lv_anim_start(&a);
  }

  void Slide(lv_obj_t* parent, int y, const std::string& label, std::function<void()> action) {
    lv_obj_t* track = Box(parent, kMargin, y, w - 2 * kMargin, kSlideHeight, kEraseTrack, kSlideHeight / 2);
    Gradient(track, 0x2F1115, kEraseTrackBottom);
    Border(track, kEraseGlow, 4);
    const int inner = w - 2 * kMargin - kSlideHeight - 90;
    lv_obj_t* l = Line(track, label, 52, true, kText, 0, 0, inner);
    lv_obj_align(l, LV_ALIGN_CENTER, kSlideHeight / 2, 0);
    lv_obj_t* handle = Box(track, HandleHome(), HandleHome(), kHandle, kHandle, kEraseGlow, kHandle / 2);
    Gradient(handle, 0xF55E5B, kEraseDeep);
    Border(handle, 0xFF9390, 2);
    lv_obj_t* arrow = Line(handle, "›", 110, true, kVoid, 0, 0, kHandle);
    lv_obj_align(arrow, LV_ALIGN_CENTER, 0, -8);
    lv_obj_t* hint = Line(parent, "Hold the power key for 3 seconds", 46, false, kText, kMargin, y - 80, w - 2 * kMargin);
    lv_obj_set_hidden(hint, true);
    lv_obj_set_style_outline_color(track, lv_color_hex(kText), 0);
    lv_obj_set_style_outline_pad(track, 8, 0);
    ctls.push_back({ label, track, [this, action = std::move(action)] { Answer(action); }, handle, hint });

    lv_obj_set_clickable(handle, true);
    lv_obj_add_event_cb(
        handle,
        [](lv_event_t* e) {
          auto* self = static_cast<Impl*>(lv_event_get_user_data(e));
          Ctl* c = self->CtlOf(static_cast<lv_obj_t*>(lv_event_get_current_target(e)));
          if (c == nullptr || !self->live) return;
          const int travel = self->Travel(*c);
          lv_point_t p;
          lv_indev_get_point(lv_indev_active(), &p);
          switch (lv_event_get_code(e)) {
            case LV_EVENT_PRESSED:
              lv_anim_delete(c->handle, SetHandle);
              self->drag_start = p.x - (lv_obj_get_x(c->handle) - HandleHome());
              break;
            case LV_EVENT_PRESSING:
              SetHandle(c->handle, HandleHome() + std::clamp<int>(p.x - self->drag_start, 0, travel));
              break;
            case LV_EVENT_RELEASED:
              if (p.x - self->drag_start >= travel * 9 / 10) {
                const auto action = c->action;
                action();
              } else {
                self->ReturnHandle(c->handle);
              }
              break;
            case LV_EVENT_PRESS_LOST:
              self->ReturnHandle(c->handle);
              break;
            default:
              break;
          }
        },
        LV_EVENT_ALL, this);
  }

  // Keys: the same end as the drag, by holding power for three seconds. The handle shows the time.
  void StartHold(const Ctl& c) {
    lv_anim_delete(c.handle, SetHandle);
    lv_anim_t a;
    lv_anim_init(&a);
    lv_anim_set_var(&a, c.handle);
    lv_anim_set_user_data(&a, this);
    lv_anim_set_exec_cb(&a, SetHandle);
    lv_anim_set_values(&a, HandleHome(), HandleHome() + Travel(c));
    lv_anim_set_duration(&a, kEraseHoldMs);
    lv_anim_set_completed_cb(&a, [](lv_anim_t* an) {
      auto* self = static_cast<Impl*>(lv_anim_get_user_data(an));
      if (!self->select_down || self->focus >= self->ctls.size()) return;
      const auto action = self->ctls[self->focus].action;
      action();
    });
    lv_anim_start(&a);
  }
  void StopHold() {
    if (select_down && focus < ctls.size() && ctls[focus].handle != nullptr) ReturnHandle(ctls[focus].handle);
    select_down = false;
  }

  void ShowFocus() {
    for (size_t i = 0; i < ctls.size(); ++i) {
      lv_obj_set_style_outline_width(ctls[i].obj, focus_shown && i == focus ? 6 : 0, 0);
      if (ctls[i].hint != nullptr) lv_obj_set_hidden(ctls[i].hint, !(focus_shown && i == focus));
    }
    if (focus_shown && focus < ctls.size()) lv_obj_scroll_to_view(ctls[focus].obj, LV_ANIM_ON);
  }

  void FocusOn(const std::string& name) {
    for (size_t i = 0; i < ctls.size(); ++i)
      if (ctls[i].name == name) focus = i;
  }

  void Key(NavKey key, bool down) {
    if (!live) return;
    if (scroller != nullptr) {
      if (key == NavKey::kSelect) {
        if (!down && select_down && !ctls.empty()) {
          const auto action = ctls[0].action;
          action();
          return;
        }
        select_down = down;
      } else if (down) {
        const int page = lv_obj_get_height(scroller) * 8 / 10;
        lv_obj_scroll_by_bounded(scroller, 0, key == NavKey::kUp ? page : -page, LV_ANIM_ON);
      }
      return;
    }
    if (ctls.empty()) return;
    if (key != NavKey::kSelect) {
      if (!down) return;
      StopHold();
      if (focus_shown) focus = (focus + (key == NavKey::kDown ? 1 : ctls.size() - 1)) % ctls.size();
      focus_shown = true;
      ShowFocus();
      return;
    }
    if (down) {
      if (!focus_shown) {  // show what power would press before it does
        focus_shown = true;
        ShowFocus();
        return;
      }
      if (select_down) return;
      select_down = true;
      if (ctls[focus].handle != nullptr) StartHold(ctls[focus]);
    } else if (select_down) {
      if (ctls[focus].handle != nullptr) {
        StopHold();
      } else {
        select_down = false;
        const auto action = ctls[focus].action;
        action();
      }
    }
  }

  void DrawKeys() {
    Term& t = *term;
    if (t.keys != nullptr) {  // one of its keys may be the one being handled
      lv_obj_set_hidden(t.keys, true);
      lv_obj_delete_async(t.keys);
    }
    // The old keys point at their entries until they are gone.
    old_keys = std::move(t.key_list);
    t.key_list.clear();
    constexpr int kKeyH = 158, kKeyGap = 12, kSide = 16;
    t.keys = Box(scr, 0, h - 6 * (kKeyH + kKeyGap) - 50, w, 6 * (kKeyH + kKeyGap), kObsidian);
    struct K {
      std::string name;
      int wide = 2;
    };
    auto chars = [](const char* s) {
      std::vector<K> row;
      for (; *s != 0; ++s) row.push_back({ std::string(1, *s) });
      return row;
    };
    std::vector<std::vector<K>> rows;
    rows.push_back({ { "Last", 5 }, { "Clear", 5 }, { "Stop", 5 }, { "Del", 5 } });
    rows.push_back(chars("1234567890"));
    if (t.symbols) {
      rows.push_back(chars("!@#$%^&*()"));
      rows.push_back(chars("-_=+[]{}\\|"));
      rows.push_back(chars(";:'\"`~<>,?"));
    } else {
      rows.push_back(chars(t.shift ? "QWERTYUIOP" : "qwertyuiop"));
      rows.push_back(chars(t.shift ? "ASDFGHJKL" : "asdfghjkl"));
      rows.push_back({ { "Shift", 3 } });
      for (const K& k : chars(t.shift ? "ZXCVBNM" : "zxcvbnm")) rows.back().push_back(k);
      rows.back().push_back({ "|", 3 });
    }
    rows.push_back({ { "Sym", 3 }, { "/", 2 }, { "-", 2 }, { " ", 7 }, { ".", 2 }, { "Enter", 4 } });
    const int unit = (w - 2 * kSide) / 20;
    for (size_t r = 0; r < rows.size(); ++r) {
      int units = 0;
      for (const K& k : rows[r]) units += k.wide;
      int x = (w - units * unit) / 2;
      for (const K& k : rows[r]) {
        const bool enter = k.name == "Enter", on = k.name == "Shift" && t.shift, stop = k.name == "Stop";
        lv_obj_t* b = Box(t.keys, x + kKeyGap / 2, r * (kKeyH + kKeyGap), k.wide * unit - kKeyGap, kKeyH,
                          enter || on ? kEmerald : stop ? kEraseTrack : kCard, 20);
        if (enter || on) {
          Gradient(b, kEmeraldGlow, kEmeraldDeep);
        } else if (stop) {
          Gradient(b, kEraseCardTop, kEraseTrackBottom);
          Border(b, kEraseGlow, 2);
        } else {
          Gradient(b, kCardTop, kCardBottom);
          Border(b, kEdge, 2);
        }
        const std::string label = k.name == " " ? "space" : k.name == "Sym" && t.symbols ? "abc" : k.name == "Sym" ? "#+=" : k.name;
        lv_obj_t* l = Line(b, label, label.size() == 1 ? 60 : 44, true,
                           enter || on ? kOnEmerald : stop ? kEraseGlow : kText, 0, 0, k.wide * unit);
        lv_obj_center(l);
        lv_obj_set_clickable(b, true);
        lv_obj_set_style_bg_color(b, lv_color_hex(kElevated), LV_STATE_PRESSED);
        t.key_list.push_back(std::unique_ptr<Term::TermKey>(new Term::TermKey{ this, k.name, b }));
        // When the finger lands, so fast typing loses nothing.
        auto pressed = [](lv_event_t* e) {
          auto* key = static_cast<Term::TermKey*>(lv_event_get_user_data(e));
          const std::string name = key->name;
          key->self->TermPress(name);
        };
        lv_obj_add_event_cb(b, pressed, LV_EVENT_PRESSED, t.key_list.back().get());
        if (k.name == "Del") lv_obj_add_event_cb(b, pressed, LV_EVENT_LONG_PRESSED_REPEAT, t.key_list.back().get());
        x += k.wide * unit;
      }
    }
  }
  std::vector<std::unique_ptr<Term::TermKey>> old_keys;

  void TermPress(const std::string& key) {
    if (term == nullptr || !live) return;
    Term& t = *term;
    if (key == "Shift" || key == "Sym") {
      if (key == "Shift") t.shift = !t.shift;
      if (key == "Sym") t.symbols = !t.symbols;
      return DrawKeys();
    }
    if (key == "Stop") {
      const auto stop = t.stop;
      return stop();
    }
    if (key == "Del") {
      if (!t.line.empty()) t.line.pop_back();
    } else if (key == "Last") {
      t.line = t.last;
    } else if (key == "Clear") {
      t.text.clear();
      t.changed = true;
    } else if (key == "Enter") {
      if (t.line.find_first_not_of(' ') == std::string::npos) return;
      const std::string line = t.last = t.line;
      t.line.clear();
      ShowTermLine();
      TermText("$ " + line + "\n");
      const auto run = t.run;
      return run(line);
    } else if (key.size() == 1 && t.line.size() < 1000) {
      t.line += key;
      if (t.shift && !t.symbols) {
        t.shift = false;
        DrawKeys();
      }
    }
    ShowTermLine();
  }

  void ShowTermLine() {
    // The end of a long line is where it is being typed.
    const size_t fit = (w - 2 * kMargin - 40) / std::max<int>(1, Measure("M", Mono(46)).x) - 4;
    const std::string& s = term->line;
    lv_label_set_text(term->input, ("$ " + (s.size() > fit ? s.substr(s.size() - fit) : s) + "_").c_str());
  }

  void TermText(const std::string& text) {
    Term& t = *term;
    for (const char c : text) {
      if (t.escape == 1) {
        t.escape = c == '[' ? 2 : 0;
      } else if (t.escape == 2) {
        if (c >= '@' && c <= '~') t.escape = 0;
      } else if (c == 0x1b) {
        t.escape = 1;
      } else if (c == '\n' || (c >= ' ' && c <= '~')) {
        t.text += c;
      } else if (c == '\t') {
        t.text += "  ";
      } else if (c != '\r') {
        t.text += '?';
      }
    }
    if (t.text.size() > kTerminalMax) {
      t.text.erase(0, t.text.size() - kTerminalMax * 3 / 4);
      t.text.erase(0, t.text.find('\n') + 1);
    }
    t.changed = true;
  }

  // At most ten times a second, whatever a command prints.
  void DrawTermText() {
    if (term == nullptr || !term->changed) return;
    term->changed = false;
    const bool at_end = lv_obj_get_scroll_bottom(term->box) < 60;
    lv_label_set_text(term->out, term->text.c_str());
    lv_obj_update_layout(term->box);
    if (at_end) lv_obj_scroll_to_y(term->box, LV_COORD_MAX, LV_ANIM_OFF);
  }

  void Cancel(int y, std::function<void()> action) {
    lv_obj_t* b = Box(scr, (w - 500) / 2, y, 500, kMinTouch, kObsidian, kRadius);
    lv_obj_t* l = Line(b, "Cancel", 56, true, kText, 0, 0, 500);
    lv_obj_center(l);
    AddControl("Cancel", b, std::move(action));
  }
};

std::unique_ptr<Screens> Screens::Create(Display* display, const std::string& res_dir) {
  auto impl = std::make_unique<Impl>();
  impl->display = display;
  impl->w = display->width();
  impl->h = display->height();
  impl->ttf[0] = ReadFile(res_dir + "/Barlow-Medium.ttf");
  impl->ttf[1] = ReadFile(res_dir + "/Barlow-Bold.ttf");
  impl->mono_ttf = ReadFile(res_dir + "/RobotoMono-Medium.ttf");  // the terminal works without it
  if (impl->ttf[0].empty() || impl->ttf[1].empty()) return nullptr;
  if (impl->Font(40, false) == LV_FONT_DEFAULT || impl->Font(58, true) == LV_FONT_DEFAULT) return nullptr;

  // Without the art the screens still work.
  png_image img = {};
  img.version = PNG_IMAGE_VERSION;
  if (png_image_begin_read_from_file(&img, (res_dir + "/home.png").c_str()) != 0 &&
      img.width == static_cast<uint32_t>(impl->w) && img.height <= static_cast<uint32_t>(impl->h)) {
    img.format = PNG_FORMAT_BGRA;
    impl->art_pixels.resize(PNG_IMAGE_SIZE(img));
    if (png_image_finish_read(&img, nullptr, impl->art_pixels.data(), 0, nullptr) != 0) {
      impl->art.header.magic = LV_IMAGE_HEADER_MAGIC;
      impl->art.header.cf = LV_COLOR_FORMAT_XRGB8888;
      impl->art.header.w = img.width;
      impl->art.header.h = img.height;
      impl->art.header.stride = img.width * 4;
      impl->art.data_size = impl->art_pixels.size();
      impl->art.data = impl->art_pixels.data();
    } else {
      impl->art_pixels.clear();
    }
  }
  png_image_free(&img);
  return std::unique_ptr<Screens>(new Screens(std::move(impl)));
}

Screens::Screens(std::unique_ptr<Impl> impl) : impl_(std::move(impl)) {}
Screens::~Screens() = default;

void Screens::ReleaseKeys() { impl_->StopHold(); }

void Screens::Toast(const std::string& text, int ms) {
  lv_obj_clean(lv_layer_top());
  if (text.empty()) return;
  Impl& m = *impl_;
  lv_obj_t* box = Box(lv_layer_top(), kMargin, m.h - 260, m.w - 2 * kMargin, 170, kElevated, kRadius);
  Gradient(box, kElevated, kCard);
  Border(box, kEmeraldGlow, 3);
  lv_obj_t* l = m.Line(box, text, 46, true, kText, 0, 0, m.w - 2 * kMargin - 60);
  lv_obj_center(l);
  lv_obj_delete_delayed(box, ms);
}

void Screens::Home(const HomeState& st, std::function<void(HomeChoice)> done) {
  Impl& m = *impl_;
  m.NewScreen();
  m.Art();
  const int width = m.w - 2 * kMargin;
  AccentBar(m.scr, kMargin, 1364, width, 2, kEdgeSubtle);
  AccentBar(m.scr, kMargin, 1363, 220, 4, kEmeraldGlow);
  m.Line(m.scr, "RYU RECOVERY", 112, true, kEmeraldGlow, kMargin, 1380, width);

  // Sleek obsidian status pills for installed slots.
  struct SlotPill {
    char slot;
    std::string label;
    bool primary;
  };
  std::vector<SlotPill> pills;
  for (char slot : { 'A', 'B' }) {
    const std::string what = slot == st.android_slot ? st.android : slot == st.linux_slot ? st.linux_name : "";
    if (!what.empty()) pills.push_back({ slot, std::string("Slot ") + slot + "  " + what, slot == st.android_slot });
  }
  if (pills.empty()) {
    m.Line(m.scr, "Nothing to start was found", 42, false, kDim, kMargin, 1522, width);
  } else {
    const int pill_gap = 20;
    const int max_pill_w = pills.size() == 1 ? width : (width - pill_gap) / 2;
    int px = kMargin;
    for (const auto& sp : pills) {
      const int text_max = max_pill_w - 86;
      const lv_point_t sz = Impl::Measure(sp.label, m.Font(34, false));
      const int pw = std::clamp(sz.x + 86, 220, max_pill_w);
      lv_obj_t* pill = Box(m.scr, px, 1516, pw, 64, kDeep, 32);
      Gradient(pill, kCard, kDeep);
      Border(pill, sp.primary ? kEmerald : kEdge, 2);
      Box(pill, 24, 24, 16, 16, sp.primary ? kEmeraldGlow : kEmerald, 8);
      lv_obj_t* lbl = m.Line(pill, sp.label, 34, false, kText, 54, 0, text_max);
      lv_obj_align(lbl, LV_ALIGN_LEFT_MID, 54, 0);
      px += pw + pill_gap;
    }
  }
  // USB debugging status dot + label.
  Box(m.scr, kMargin + 4, 1618, 16, 16, st.usb_debug ? kEmeraldGlow : kDim, 8);
  m.Line(m.scr, st.usb_debug ? "USB debugging is on" : "USB debugging is off", 38, false,
         st.usb_debug ? kEmeraldGlow : kDim, kMargin + 34, 1602, width - 34);

  auto pick = [done](HomeChoice c) { return [done, c] { done(c); }; };
  int y = 1690;
  if (st.android_slot != 0) {
    m.Button(m.scr, { kMargin, y, width, 210 }, "Start Android", std::string("Slot ") + st.android_slot,
             Impl::Main(), pick(HomeChoice::kStartAndroid));
    y += 240;
  }
  if (st.linux_slot != 0) {
    m.Button(m.scr, { kMargin, y, width, 210 }, "Start " + st.linux_name, std::string("Slot ") + st.linux_slot,
             { kCard, kText, kEmerald, 3, 68 }, pick(HomeChoice::kStartLinux));
    y += 240;
  }
  const struct {
    const char *name, *sub;
    HomeChoice choice;
    int row, across;
  } tiles[] = {
    { "Install", "Update or zip", HomeChoice::kInstall, 0, 2 },
    { "Wipe", st.linux_slot != 0 ? "Android or Linux" : "Apps, files, settings", HomeChoice::kWipe, 0, 2 },
    { "Rescue", "Logs, safe mode", HomeChoice::kRescue, 1, 3 },
    { "Tools", "Files, flash, checks", HomeChoice::kTools, 1, 3 },
    { "Advanced", "USB, fastboot", HomeChoice::kAdvanced, 1, 3 },
  };
  int row = 0, x = kMargin;
  for (const auto& t : tiles) {
    if (t.row != row) row = t.row, x = kMargin;
    const int wide = (width - (t.across - 1) * kGap) / t.across;
    lv_obj_t* tile = m.Button(m.scr, { x, y + row * 250, wide, 220 }, t.name, t.sub, {}, pick(t.choice));
    const bool is_wipe = t.choice == HomeChoice::kWipe;
    const bool is_install = t.choice == HomeChoice::kInstall;
    const uint32_t dot_col = is_wipe ? kEraseGlow : is_install ? kEmeraldGlow : kEmerald;
    // Sleek top-right tactical status well + accent micro-bar.
    lv_obj_t* well = Box(tile, wide - 60, 26, 28, 28, kDeep, 14);
    Border(well, is_wipe ? 0x5A2324 : kEdge, 2);
    Box(well, 6, 6, 12, 12, dot_col, 6);
    if (is_wipe || is_install) {
      AccentBar(tile, 34, 2, 76, 3, dot_col, LV_OPA_80);
    }
    x += wide + kGap;
  }
}

void Screens::List(const std::string& title, const std::string& body, const std::vector<std::string>& items,
                   size_t selected, std::function<void(int)> done, bool can_go_back) {
  Impl& m = *impl_;
  m.NewScreen();
  m.Head(title, can_go_back ? std::function<void()>([done] { done(-1); }) : nullptr);
  const int top = m.Paragraph(m.scr, body, 42, false, kDim, 320, 1000) + 30;
  if (!body.empty()) m.list_body = lv_obj_get_child(m.scr, lv_obj_get_child_count(m.scr) - 1);
  lv_obj_t* box = lv_obj_create(m.scr);
  lv_obj_set_pos(box, 0, top);
  lv_obj_set_size(box, m.w, m.h - top);
  lv_obj_set_scroll_dir(box, LV_DIR_VER);
  lv_obj_set_scrollbar_mode(box, LV_SCROLLBAR_MODE_OFF);
  lv_obj_set_style_pad_bottom(box, 80, 0);
  int y = 20;
  for (size_t i = 0; i < items.size(); ++i, y += 180) {
    m.Button(box, { kMargin, y, m.w - 2 * kMargin, 160 }, items[i], "", { kCard, kText, kEdge, 2, 52 },
             [done, i] { done(static_cast<int>(i)); });
  }
  if (!items.empty()) {
    m.focus = (can_go_back ? 1 : 0) + std::min(selected, items.size() - 1);
    lv_obj_scroll_to_view(m.ctls[m.focus].obj, LV_ANIM_OFF);
  }
}

void Screens::UpdateListBody(const std::string& body) {
  Impl& m = *impl_;
  if (m.list_body != nullptr && lv_obj_check_type(m.list_body, &lv_label_class)) {
    lv_label_set_text(m.list_body, body.c_str());
  }
}

void Screens::Wipe(bool has_linux, const std::string& linux_name,
                   std::function<void(std::optional<WipeTarget>)> done) {
  Impl& m = *impl_;
  m.NewScreen();
  auto none = [done] { done(std::nullopt); };
  m.Head("Wipe", none);
  m.Line(m.scr, "Choose what to erase. Nothing happens until you slide.", 46, false, kDim, kMargin, 320,
         m.w - 2 * kMargin);

  struct Option {
    std::string name, sub, headline, body, slide;
    WipeTarget target;
    lv_obj_t *box = nullptr, *ring = nullptr;
  };
  auto options = std::make_shared<std::vector<Option>>();
  const std::string again = "You can't start " + linux_name + " again until it is reinstalled.\n";
  const std::string fresh = "Android itself stays and starts as new.\n";
  options->push_back({ "Android", "Apps, photos, files and settings", "Android's apps, photos and files",
                       fresh + (has_linux ? linux_name + " and its files stay.\n" : "") + "This can't be undone.",
                       "Slide to erase Android", WipeTarget::kAndroid });
  if (has_linux) {
    options->push_back({ linux_name, "The whole Linux system and its files", linux_name + " and all its files",
                         "Android and your Android files stay.\n" + again + "This can't be undone.",
                         "Slide to erase " + linux_name, WipeTarget::kLinux });
    options->push_back({ "Both", "Everything above", "Android and " + linux_name + ", with all their files",
                         fresh + again + "This can't be undone.", "Slide to erase both", WipeTarget::kBoth });
  }
  const size_t fixed = options->size() + 1;  // Back and the options; the rest is rebuilt
  auto lower = std::make_shared<lv_obj_t*>(nullptr);

  auto choose = [&m, options, lower, fixed, done](size_t chosen) {
    for (size_t i = 0; i < options->size(); ++i) {
      const Option& o = (*options)[i];
      Border(o.box, i == chosen ? kEraseGlow : kEdge, i == chosen ? 4 : 2);
      Gradient(o.box, i == chosen ? kEraseCardTop : kCardTop, i == chosen ? kCard : kCardBottom);
      Border(o.ring, i == chosen ? kEraseGlow : kDim, 6);
      lv_obj_set_style_opa(lv_obj_get_child(o.ring, 0), i == chosen ? LV_OPA_COVER : LV_OPA_TRANSP, 0);
    }
    if (*lower != nullptr) lv_obj_delete(*lower);
    const Impl::Ctl cancel = m.ctls.back();
    m.ctls.resize(fixed);
    lv_obj_t* box = *lower = Box(m.scr, 0, 1280, m.w, 1300, kObsidian);
    const Option& o = (*options)[chosen];
    m.Line(box, "This will erase", 46, false, kDim, kMargin, 0, m.w - 2 * kMargin);
    const int y = m.Paragraph(box, o.headline, 72, true, kErase, 60, 270) + 40;
    m.Paragraph(box, o.body, 46, false, kText, y, 1080 - y);
    m.Slide(box, 1100, o.slide, [done, t = o.target] { done(t); });
    m.ctls.push_back(cancel);
    m.ShowFocus();
  };

  int y = 450;
  for (size_t i = 0; i < options->size(); ++i, y += 250) {
    Option& o = (*options)[i];
    o.box = m.Button(m.scr, { kMargin, y, m.w - 2 * kMargin, 220 }, o.name, o.sub, {}, [choose, i] { choose(i); },
                     false, 90);
    o.ring = Box(o.box, 0, 0, 56, 56, kCard, 28);
    Border(o.ring, kDim, 6);
    lv_obj_align(o.ring, LV_ALIGN_RIGHT_MID, -44, 0);
    lv_obj_t* dot = Box(o.ring, 0, 0, 28, 28, kEraseGlow, 14);
    lv_obj_center(dot);
    lv_obj_set_style_opa(dot, LV_OPA_TRANSP, 0);
  }
  m.Cancel(2590, none);
  m.focus = 1;
}

void Screens::Confirm(const std::string& title, const std::string& body, const std::string& yes,
                      std::function<void(bool)> done) {
  Impl& m = *impl_;
  m.NewScreen();
  m.Head(title, [done] { done(false); });
  m.Paragraph(m.scr, body, 48, false, kText, 380, 1700);
  m.Button(m.scr, { kMargin, 2180, m.w - 2 * kMargin, 190 }, yes, "", {}, [done] { done(true); });
  m.Button(m.scr, { kMargin, 2400, m.w - 2 * kMargin, 190 }, "Cancel", "", Impl::Main(), [done] { done(false); });
  m.FocusOn("Cancel");
}

void Screens::ConfirmRows(const std::string& title, const std::string& headline, const std::string& body,
                          const std::vector<std::pair<std::string, std::string>>& rows, const std::string& yes,
                          std::function<void(bool)> done, bool warning) {
  Impl& m = *impl_;
  m.NewScreen();
  m.Head(title, [done] { done(false); });
  const int row_h = rows.empty() ? 0 : 70 + 95 * static_cast<int>(rows.size());
  int y = m.Paragraph(m.scr, headline, 62, true, warning ? kEraseGlow : kText, 360, 320) + 24;
  y = m.Paragraph(m.scr, body, 44, false, kDim, y, 2060 - row_h - y) + 36;
  if (!rows.empty()) {
    const int width = m.w - 2 * kMargin;
    lv_obj_t* card = Box(m.scr, kMargin, y, width, row_h, kCard, kRadius);
    Gradient(card, warning ? kEraseCardTop : kCardTop, kCardBottom);
    Border(card, warning ? kEraseGlow : kEdge, 2);
    AccentBar(card, 36, 2, width - 72, 3, warning ? kEraseGlow : kEmerald, LV_OPA_90);
    for (size_t i = 0; i < rows.size(); ++i) {
      const int ry = 45 + 95 * static_cast<int>(i);
      if (i > 0) Box(card, 44, ry - 26, width - 88, 2, kEdgeSubtle);
      m.Line(card, rows[i].first, 42, false, kDim, 44, ry, 340);
      lv_obj_t* v = m.Line(card, rows[i].second, 42, true, kText, 0, ry, width - 88 - 360);
      lv_obj_align(v, LV_ALIGN_TOP_RIGHT, -44, ry);
    }
  }
  const Impl::ButtonStyle yes_style = warning ? Impl::ButtonStyle{ kEraseCardTop, kEraseGlow, kEraseGlow, 3, 58 }
                                              : Impl::ButtonStyle{};
  m.Button(m.scr, { kMargin, 2180, m.w - 2 * kMargin, 190 }, yes, "", yes_style, [done] { done(true); });
  m.Button(m.scr, { kMargin, 2400, m.w - 2 * kMargin, 190 }, "Cancel", "", Impl::Main(), [done] { done(false); });
  m.FocusOn("Cancel");
}

void Screens::Erase(const std::string& title, const std::string& body, const std::string& what,
                    std::function<void(bool)> done) {
  Impl& m = *impl_;
  m.NewScreen();
  m.Head(title, [done] { done(false); });
  m.Paragraph(m.scr, body, 48, false, kText, 380, 1850);
  m.Slide(m.scr, 2380, "Slide to erase " + what, [done] { done(true); });
  m.Cancel(2590, [done] { done(false); });
  m.FocusOn("Cancel");
}

void Screens::Message(const std::string& title, const std::string& headline, const std::string& body,
                      const std::vector<std::pair<std::string, std::string>>& rows, std::function<void()> done,
                      const std::string& button) {
  Impl& m = *impl_;
  m.NewScreen();
  m.Head(title, done);
  const int row_h = rows.empty() ? 0 : 70 + 95 * static_cast<int>(rows.size());
  int y = m.Paragraph(m.scr, headline, 66, true, kText, 380, 400) + 30;
  y = m.Paragraph(m.scr, body, 48, false, kDim, y, 2250 - row_h - y) + 60;
  if (!rows.empty()) {
    const int width = m.w - 2 * kMargin;
    lv_obj_t* card = Box(m.scr, kMargin, y, width, row_h, kCard, kRadius);
    Gradient(card, kCardTop, kCardBottom);
    Border(card, kEdge, 2);
    AccentBar(card, 36, 2, width - 72, 3, kEmerald, LV_OPA_90);
    for (size_t i = 0; i < rows.size(); ++i) {
      const int ry = 45 + 95 * static_cast<int>(i);
      if (i > 0) Box(card, 44, ry - 26, width - 88, 2, kEdgeSubtle);
      m.Line(card, rows[i].first, 44, false, kDim, 44, ry, 330);
      lv_obj_t* v = m.Line(card, rows[i].second, 44, true, kText, 0, ry, width - 88 - 350);
      lv_obj_align(v, LV_ALIGN_TOP_RIGHT, -44, ry);
    }
  }
  m.Button(m.scr, { kMargin, 2380, m.w - 2 * kMargin, 190 }, button, "", Impl::Main(), done);
  m.FocusOn(button);
}

void Screens::Progress(const std::string& title, const std::string& detail, float fraction,
                       const std::string& recent_lines) {
  Impl& m = *impl_;
  const int width = m.w - 2 * kMargin;
  if (m.bar == nullptr || title != m.progress_title || detail != m.progress_detail) {
    m.NewScreen();
    m.Art();
    m.progress_title = title;
    m.progress_detail = detail;
    m.progress_lines.clear();
    m.Line(m.scr, title, 100, true, kText, kMargin, 1410, width);
    m.Line(m.scr, detail, 46, false, kDim, kMargin, 1545, width);
    lv_obj_t* track = Box(m.scr, kMargin, 1680, width, 34, kDeep, 17);
    Border(track, kEdge, 2);
    m.bar = Box(track, 0, 0, 0, 30, kEmerald, 15);
    Gradient(m.bar, kEmeraldGlow, kEmerald);
    m.bar_unknown = false;
    m.percent = m.Line(m.scr, " ", 64, true, kEmeraldGlow, kMargin, 1742, width);
    lv_obj_t* log_card = Box(m.scr, kMargin, 1850, width, 640, kDeep, 26);
    Border(log_card, kEdge, 2);
    AccentBar(log_card, 32, 2, width - 64, 3, kEmerald, LV_OPA_70);
    m.lines = lv_label_create(log_card);
    lv_obj_set_style_text_font(m.lines, m.Font(40, false), 0);
    lv_obj_set_style_text_color(m.lines, lv_color_hex(kText), 0);
    lv_label_set_text(m.lines, "");
    lv_label_set_long_mode(m.lines, LV_LABEL_LONG_MODE_CLIP);
    lv_obj_set_pos(m.lines, 36, 36);
    lv_obj_set_size(m.lines, width - 72, 568);
    m.Line(m.scr, "Keep the phone charged. Don't turn it off.", 46, false, kDim, kMargin, 2560, width);
  }
  if (fraction < 0) {
    if (!m.bar_unknown) {
      m.bar_unknown = true;
      lv_obj_set_width(m.bar, width / 4);
      lv_label_set_text(m.percent, "");
      lv_anim_t a;
      lv_anim_init(&a);
      lv_anim_set_var(&a, m.bar);
      lv_anim_set_exec_cb(&a, Impl::SetHandle);
      lv_anim_set_values(&a, 0, width - width / 4);
      lv_anim_set_duration(&a, 1400);
      lv_anim_set_reverse_duration(&a, 1400);
      lv_anim_set_repeat_count(&a, LV_ANIM_REPEAT_INFINITE);
      lv_anim_start(&a);
    }
  } else {
    if (m.bar_unknown) {
      m.bar_unknown = false;
      lv_anim_delete(m.bar, Impl::SetHandle);
      lv_obj_set_x(m.bar, 0);
    }
    const float f = std::min(fraction, 1.0f);
    lv_obj_set_width(m.bar, static_cast<int>(width * f));
    const std::string text = std::to_string(static_cast<int>(f * 100)) + "%";
    if (text != lv_label_get_text(m.percent)) lv_label_set_text(m.percent, text.c_str());
  }
  if (recent_lines != m.progress_lines) {
    m.progress_lines = recent_lines;
    lv_label_set_text(m.lines, recent_lines.c_str());
  }
}

void Screens::Text(const std::string& title, const std::string& text, std::function<void()> done) {
  Impl& m = *impl_;
  m.NewScreen();
  m.Head(title, done);
  std::string clean = text;
  for (char& c : clean)
    if ((static_cast<unsigned char>(c) < ' ' && c != '\n') || static_cast<unsigned char>(c) > '~') c = c == '\t' ? ' ' : '?';
  lv_obj_t* box = lv_obj_create(m.scr);
  lv_obj_set_pos(box, 0, 320);
  lv_obj_set_size(box, m.w, m.h - 320);
  lv_obj_set_scroll_dir(box, LV_DIR_VER);
  lv_obj_set_style_pad_bottom(box, 80, 0);
  // One label per block of lines: LVGL skips the blocks that are off the screen.
  int y = 0;
  for (size_t at = 0; at < clean.size();) {
    size_t end = at;
    for (int n = 0; n < 40 && end != std::string::npos; ++n) end = clean.find('\n', end == at && n == 0 ? at : end + 1);
    const std::string block = clean.substr(at, end == std::string::npos ? end : end - at);
    y = m.Paragraph(box, block.empty() ? " " : block, 34, false, kText, y, LV_COORD_MAX);
    at = end == std::string::npos ? clean.size() : end + 1;
  }
  m.scroller = box;
}

void Screens::Terminal(const std::string& note, std::function<void(const std::string&)> run,
                       std::function<void()> stop, std::function<void()> done) {
  Impl& m = *impl_;
  m.NewScreen();
  m.Head("Terminal", std::move(done));
  m.term = std::make_unique<Impl::Term>();
  Impl::Term& t = *m.term;
  t.run = std::move(run);
  t.stop = std::move(stop);
  m.DrawKeys();
  const int bottom = lv_obj_get_style_y(t.keys, LV_PART_MAIN);
  lv_obj_t* bar = Box(m.scr, kMargin - 20, bottom - 130, m.w - 2 * (kMargin - 20), 110, kDeep, 20);
  Border(bar, kEdge, 2);
  AccentBar(bar, 0, 18, 6, 74, kEmeraldGlow);
  t.input = lv_label_create(bar);
  lv_obj_set_style_text_font(t.input, m.Mono(46), 0);
  lv_obj_set_style_text_color(t.input, lv_color_hex(kEmeraldGlow), 0);
  lv_obj_align(t.input, LV_ALIGN_LEFT_MID, 28, 0);
  t.box = lv_obj_create(m.scr);
  lv_obj_set_pos(t.box, 0, 310);
  lv_obj_set_size(t.box, m.w, bottom - 130 - 310 - 20);
  lv_obj_set_scroll_dir(t.box, LV_DIR_VER);
  t.out = lv_label_create(t.box);
  lv_obj_set_style_text_font(t.out, m.Mono(34), 0);
  lv_obj_set_style_text_color(t.out, lv_color_hex(kText), 0);
  lv_obj_set_pos(t.out, kMargin - 20, 0);
  lv_obj_set_width(t.out, m.w - 2 * (kMargin - 20));
  m.scroller = t.box;
  m.ShowTermLine();
  m.TermText(note + "\n");
  m.DrawTermText();
  t.timer = lv_timer_create([](lv_timer_t* timer) { static_cast<Impl*>(lv_timer_get_user_data(timer))->DrawTermText(); },
                            100, &m);
}

void Screens::TerminalOutput(const std::string& text) {
  if (impl_->term != nullptr) impl_->TermText(text);
}
void Screens::TerminalKey(const std::string& key) { impl_->TermPress(key); }
std::string Screens::TerminalLine() const { return impl_->term == nullptr || !impl_->live ? "" : impl_->term->line; }
std::string Screens::TerminalText() const { return impl_->term == nullptr ? "" : impl_->term->text; }
Rect Screens::TerminalKeyBox(const std::string& key) const {
  if (impl_->term != nullptr) {
    for (const auto& k : impl_->term->key_list) {
      if (k->name != key) continue;
      lv_obj_update_layout(k->obj);
      lv_area_t a;
      lv_obj_get_coords(k->obj, &a);
      return { a.x1, a.y1, a.x2 - a.x1 + 1, a.y2 - a.y1 + 1 };
    }
  }
  return { 0, 0, 0, 0 };
}

void Screens::SetBattery(int percent, bool charging) {
  impl_->battery_text = percent < 0 ? "" : std::to_string(percent) + "%" + (charging ? " charging" : "");
  impl_->ShowBattery();
}

void Screens::SetAppearance(const RecoverySettings& settings) {
  impl_->settings = settings;
  impl_->settings.brightness_pct = ClampBrightnessPct(settings.brightness_pct);
  impl_->pal = PaletteFor(settings.high_contrast);
}

RecoverySettings Screens::appearance() const { return impl_->settings; }

void Screens::Key(NavKey key, bool down) { impl_->Key(key, down); }

void Screens::Cancel() { impl_->live = false; }

std::vector<Screens::Control> Screens::controls() const {
  std::vector<Control> out;
  lv_obj_update_layout(impl_->scr);
  for (size_t i = 0; i < impl_->ctls.size(); ++i) {
    lv_area_t a;
    lv_obj_get_coords(impl_->ctls[i].obj, &a);
    out.push_back({ impl_->ctls[i].name, { a.x1, a.y1, lv_area_get_width(&a), lv_area_get_height(&a) },
                    impl_->focus_shown && i == impl_->focus });
  }
  return out;
}

}  // namespace ryu
