"""두두 오토클릭커 PC — PC 퍼플로 실행한 리니지 클래식 창을 보고 마우스 클릭·키 입력을 보냄"""
import os
import threading
import time
import tkinter as tk
from tkinter import messagebox, ttk

import engine
import winio
from engine import DEBUFFS, action_text

try:
    from version import VERSION
except Exception:
    VERSION = "dev"

APP = "두두 오토클릭커 PC"
HK_TOGGLE = "<ctrl>+<alt>+s"
HK_PICK = "<ctrl>+<alt>+p"
HK_TEXT = "Ctrl+Alt+S = 시작/정지 · Ctrl+Alt+P = 마우스 위치 잡기"


class App:
    def __init__(self, root):
        self.root = root
        self._confirming_start = False
        self.cfg = engine.load_cfg()
        self.lock = threading.Lock()
        self.pending_pick = None          # 위치 잡기를 기다리는 함수 (x, y) → None
        self.engine = engine.Engine(self.snapshot)
        root.title(f"{APP} v{VERSION}")
        root.geometry("720x640")
        root.minsize(640, 560)
        self._style()
        self._build()
        self.engine.start_thread()
        self._hotkeys()
        root.protocol("WM_DELETE_WINDOW", self.quit)
        self._tick()

    # ---------- 공통 ----------
    def snapshot(self):
        with self.lock:
            return self.cfg

    def save(self):
        with self.lock:
            engine.save_cfg(self.cfg)

    def _style(self):
        s = ttk.Style()
        try:
            s.theme_use("vista" if os.name == "nt" else "clam")
        except tk.TclError:
            pass
        s.configure("Title.TLabel", font=("Malgun Gothic", 15, "bold"))
        s.configure("Sub.TLabel", foreground="#6B7280")
        s.configure("Run.TButton", font=("Malgun Gothic", 11, "bold"), padding=8)

    def _hotkeys(self):
        try:
            from pynput import keyboard
            self.hk = keyboard.GlobalHotKeys({
                HK_TOGGLE: lambda: self.root.after(0, self.toggle),
                HK_PICK: lambda: self.root.after(0, self._picked),
            })
            self.hk.start()
        except Exception as e:
            self.hk = None
            print("hotkey error", e)

    def quit(self):
        self.engine.running = False
        self.engine.shutdown()
        if getattr(self, "hk", None):
            self.hk.stop()
        self.save()
        self.root.destroy()

    # ---------- 위치 잡기 ----------
    def pick(self, label, fn):
        """게임 창에서 마우스를 원하는 곳에 두고 Ctrl+Alt+P → fn(x, y) (게임 화면 기준 좌표)"""
        if not winio.is_window(self.engine.hwnd):
            messagebox.showwarning(APP, "게임 창을 먼저 고르세요 (설정 탭).")
            return
        self.pending_pick = fn
        self.pick_lbl.config(text=f"📍 {label}: 게임 창에서 원하는 곳에 마우스를 두고 Ctrl+Alt+P 를 누르세요")

    def _picked(self):
        fn, self.pending_pick = self.pending_pick, None
        self.pick_lbl.config(text="")
        if not fn or not winio.is_window(self.engine.hwnd):
            return
        mx, my = winio.cursor_pos()
        cx, cy, w, h = winio.client_rect(self.engine.hwnd)
        x, y = mx - cx, my - cy
        if not (0 <= x < w and 0 <= y < h):
            messagebox.showwarning(APP, "마우스가 게임 화면 밖에 있어요. 다시 시도하세요.")
            return
        fn(x, y)

    # ---------- 시작/정지 ----------
    def toggle(self):
        self.stop() if self.engine.running else self.start()

    def start(self):
        if self.engine.running or self._confirming_start:
            return
        hwnd = self.engine.hwnd
        if not winio.is_window(hwnd):
            messagebox.showwarning(APP, "게임 창을 찾지 못했어요. 설정 탭에서 리니지 클래식 창을 고르세요.")
            return
        self._confirming_start = True
        try:
            if not messagebox.askokcancel(
                "자동 실행 승인",
                "자동 실행을 시작할까요?\n게임 창이 맨 앞일 때만 입력합니다.",
                parent=self.root, default=messagebox.CANCEL,
            ):
                return
        finally:
            self._confirming_start = False
        if hwnd != self.engine.hwnd or not winio.is_window(hwnd):
            messagebox.showwarning(APP, "게임 창이 바뀌었거나 닫혔어요. 다시 선택해 주세요.")
            return
        self.engine.running = True
        self._run_ui()

    def stop(self):
        self.engine.running = False
        self._run_ui()

    def _run_ui(self):
        on = self.engine.running
        self.run_btn.config(text="■  정지" if on else "▶  시작")

    # ---------- 화면 ----------
    def _build(self):
        top = ttk.Frame(self.root, padding=(14, 12, 14, 4))
        top.pack(fill="x")
        ttk.Label(top, text=APP, style="Title.TLabel").pack(side="left")
        self.run_btn = ttk.Button(top, text="▶  시작", style="Run.TButton", command=self.toggle)
        self.run_btn.pack(side="right")
        bar = ttk.Frame(self.root, padding=(14, 0, 14, 6))
        bar.pack(fill="x")
        self.status = ttk.Label(bar, text="", style="Sub.TLabel")
        self.status.pack(side="left")
        ttk.Label(bar, text=HK_TEXT, style="Sub.TLabel").pack(side="right")
        self.pick_lbl = ttk.Label(self.root, text="", foreground="#2563EB", padding=(14, 0))
        self.pick_lbl.pack(fill="x")

        nb = ttk.Notebook(self.root)
        nb.pack(fill="both", expand=True, padx=12, pady=8)
        self._tab_auto(nb)
        self._tab_watch(nb)
        self._tab_debuff(nb)
        self._tab_settings(nb)

    # ===== 1. 오토클릭 =====
    def _tab_auto(self, nb):
        f = ttk.Frame(nb, padding=12)
        nb.add(f, text="1. 오토클릭")
        c = self.cfg["auto"]
        self.auto_on = tk.BooleanVar(value=c["enabled"])
        ttk.Checkbutton(f, text="사용", variable=self.auto_on, command=self._auto_save).pack(anchor="w")
        ttk.Label(f, text="정한 간격마다 클릭하거나 키를 누릅니다. 여러 개면 하나씩 차례로.", style="Sub.TLabel").pack(anchor="w", pady=(2, 8))
        self.auto_tv = ttk.Treeview(f, columns=("act", "ms"), show="headings", height=9)
        self.auto_tv.heading("act", text="동작")
        self.auto_tv.heading("ms", text="간격 (ms)")
        self.auto_tv.column("act", width=360)
        self.auto_tv.column("ms", width=120, anchor="e")
        self.auto_tv.pack(fill="both", expand=True)
        b = ttk.Frame(f)
        b.pack(fill="x", pady=8)
        ttk.Button(b, text="+ 클릭 위치 추가", command=lambda: self.pick("오토클릭 위치", self._auto_add_click)).pack(side="left")
        ttk.Button(b, text="+ 키 추가", command=self._auto_add_key).pack(side="left", padx=6)
        ttk.Button(b, text="간격 바꾸기", command=self._auto_ms).pack(side="left")
        ttk.Button(b, text="삭제", command=self._auto_del).pack(side="right")
        self._auto_fill()

    def _auto_fill(self):
        self.auto_tv.delete(*self.auto_tv.get_children())
        for i, it in enumerate(self.cfg["auto"]["items"]):
            self.auto_tv.insert("", "end", iid=str(i), values=(action_text(it["action"]), it["ms"]))

    def _auto_save(self):
        with self.lock:
            self.cfg["auto"]["enabled"] = self.auto_on.get()
        self.save()

    def _auto_add_click(self, x, y):
        ms = ask_int(self.root, "간격", "몇 ms 마다 클릭할까요?", 1000, 100, 3_600_000)
        if ms is None:
            return
        with self.lock:
            self.cfg["auto"]["items"].append({"action": {"type": "click", "x": x, "y": y}, "ms": ms})
        self.save(); self._auto_fill()

    def _auto_add_key(self):
        key = ask_key(self.root)
        if not key:
            return
        ms = ask_int(self.root, "간격", f"몇 ms 마다 {key} 를 누를까요?", 1000, 100, 3_600_000)
        if ms is None:
            return
        with self.lock:
            self.cfg["auto"]["items"].append({"action": {"type": "key", "key": key}, "ms": ms})
        self.save(); self._auto_fill()

    def _sel(self, tv):
        s = tv.selection()
        return int(s[0]) if s else None

    def _auto_ms(self):
        i = self._sel(self.auto_tv)
        if i is None:
            return
        ms = ask_int(self.root, "간격", "새 간격 (ms)", self.cfg["auto"]["items"][i]["ms"], 100, 3_600_000)
        if ms is None:
            return
        with self.lock:
            self.cfg["auto"]["items"][i]["ms"] = ms
        self.save(); self._auto_fill()

    def _auto_del(self):
        i = self._sel(self.auto_tv)
        if i is None:
            return
        with self.lock:
            self.cfg["auto"]["items"].pop(i)
        self.save(); self._auto_fill()

    # ===== 2. HP 색감지 =====
    def _tab_watch(self, nb):
        f = ttk.Frame(nb, padding=12)
        nb.add(f, text="2. HP 색감지")
        c = self.cfg["watch"]
        self.watch_on = tk.BooleanVar(value=c["enabled"])
        ttk.Checkbutton(f, text="사용", variable=self.watch_on, command=self._watch_save).pack(anchor="w")
        ttk.Label(f, text="감시 지점이 빨강(HP바)이었다가 빨강이 아니게 되면 동작을 실행합니다. (HP 50% 지점에 두면 50% 아래로 떨어질 때)",
                  style="Sub.TLabel", wraplength=640).pack(anchor="w", pady=(2, 8))
        self.watch_tv = ttk.Treeview(f, columns=("pt", "on", "now", "act"), show="headings", height=7)
        for k, t, w in (("pt", "감시 지점", 120), ("on", "켜짐", 50), ("now", "지금 색", 170), ("act", "동작 (횟수·간격)", 240)):
            self.watch_tv.heading(k, text=t)
            self.watch_tv.column(k, width=w)
        self.watch_tv.pack(fill="both", expand=True)
        b = ttk.Frame(f)
        b.pack(fill="x", pady=8)
        ttk.Button(b, text="+ 감시 지점 추가", command=lambda: self.pick("HP 감시 지점", self._watch_add)).pack(side="left")
        ttk.Button(b, text="동작 바꾸기", command=self._watch_act).pack(side="left", padx=6)
        ttk.Button(b, text="켜기/끄기", command=self._watch_toggle).pack(side="left")
        ttk.Button(b, text="삭제", command=self._watch_del).pack(side="right")
        g = ttk.Frame(f)
        g.pack(fill="x")
        self.watch_int = num_field(g, "검사 간격 (ms)", c["interval"], self._watch_save)
        self.watch_cd = num_field(g, "재실행 대기 (ms)", c["cooldown"], self._watch_save)
        self._watch_fill()

    def _watch_fill(self):
        self.watch_tv.delete(*self.watch_tv.get_children())
        cols = self.engine.state.get("colors") or []
        for i, w in enumerate(self.cfg["watch"]["items"]):
            col = cols[i] if i < len(cols) else None
            now = "—" if not col else f"{col[0]},{col[1]},{col[2]}  {'빨강 ✓' if col[3] else '빨강 아님'}"
            act = f"{action_text(w.get('action'))} × {w.get('times', 1)}회 · {w.get('delay', 300)}ms"
            self.watch_tv.insert("", "end", iid=str(i), values=(f"({w['x']}, {w['y']})", "ON" if w.get("on", True) else "OFF", now, act))

    def _watch_save(self, *_):
        with self.lock:
            c = self.cfg["watch"]
            c["enabled"] = self.watch_on.get()
            c["interval"] = int_of(self.watch_int, 200, 50)
            c["cooldown"] = int_of(self.watch_cd, 1000, 100)
        self.save()

    def _watch_add(self, x, y):
        act = ask_action(self, "HP가 떨어지면 실행할 동작")
        if act is None:
            return
        with self.lock:
            self.cfg["watch"]["items"].append({"x": x, "y": y, "on": True, **act})
        self.save(); self._watch_fill()

    def _watch_act(self):
        i = self._sel(self.watch_tv)
        if i is None:
            return
        act = ask_action(self, "실행할 동작", self.cfg["watch"]["items"][i])
        if act is None:
            return
        with self.lock:
            self.cfg["watch"]["items"][i].update(act)
        self.save(); self._watch_fill()

    def _watch_toggle(self):
        i = self._sel(self.watch_tv)
        if i is None:
            return
        with self.lock:
            it = self.cfg["watch"]["items"][i]
            it["on"] = not it.get("on", True)
        self.save(); self._watch_fill()

    def _watch_del(self):
        i = self._sel(self.watch_tv)
        if i is None:
            return
        with self.lock:
            self.cfg["watch"]["items"].pop(i)
        self.save(); self._watch_fill()

    # ===== 3. 디버프 감지 =====
    def _tab_debuff(self, nb):
        f = ttk.Frame(nb, padding=12)
        nb.add(f, text="3. 디버프 감지")
        c = self.cfg["debuff"]
        self.deb_on = tk.BooleanVar(value=c["enabled"])
        ttk.Checkbutton(f, text="사용", variable=self.deb_on, command=self._deb_save).pack(anchor="w")
        ttk.Label(f, text="버프 줄에 디버프 아이콘이 2번 연속 보이면 동작을 실행합니다. 계속 걸려 있으면 재실행 대기마다 다시 실행.",
                  style="Sub.TLabel", wraplength=640).pack(anchor="w", pady=(2, 8))
        self.deb_rows = []
        self.deb_imgs = []
        for i, d in enumerate(c["items"]):
            row = ttk.Frame(f, padding=(0, 4))
            row.pack(fill="x")
            try:
                img = tk.PhotoImage(file=os.path.join(engine.BASE, "assets", "debuff", f"{d['key']}.png")).subsample(2, 2)
                self.deb_imgs.append(img)
                ttk.Label(row, image=img).pack(side="left", padx=(0, 8))
            except Exception:
                pass
            on = tk.BooleanVar(value=d.get("on", True))
            ttk.Checkbutton(row, text=d["name"], variable=on, width=16, command=self._deb_save).pack(side="left")
            ttk.Label(row, text="기준").pack(side="left")
            thr = ttk.Spinbox(row, from_=50, to=99, width=4, command=self._deb_save)
            thr.set(d.get("thr", 70)); thr.bind("<FocusOut>", self._deb_save)
            thr.pack(side="left")
            ttk.Label(row, text="%").pack(side="left", padx=(0, 8))
            score = ttk.Label(row, text="지금 —", width=10, style="Sub.TLabel")
            score.pack(side="left")
            act_lbl = ttk.Label(row, text="", width=26)
            act_lbl.pack(side="left", padx=6)
            ttk.Button(row, text="동작 설정", command=lambda i=i: self._deb_act(i)).pack(side="right")
            self.deb_rows.append((on, thr, score, act_lbl))
        ttk.Separator(f).pack(fill="x", pady=8)
        ttk.Label(f, text="검색 영역 (게임 화면 크기에 대한 %, 왼쪽·위·오른쪽·아래)").pack(anchor="w")
        self.area_vars = []
        for a in c["areas"]:
            row = ttk.Frame(f, padding=(0, 3))
            row.pack(fill="x")
            on = tk.BooleanVar(value=a.get("on", True))
            ttk.Checkbutton(row, text=a["name"], variable=on, width=14, command=self._deb_save).pack(side="left")
            ents = []
            for k in ("x1", "y1", "x2", "y2"):
                e = ttk.Spinbox(row, from_=0, to=100, width=5, command=self._deb_save)
                e.set(round(a[k] * 100)); e.bind("<FocusOut>", self._deb_save)
                e.pack(side="left", padx=2)
                ents.append(e)
            self.area_vars.append((on, ents))
        g = ttk.Frame(f)
        g.pack(fill="x", pady=(8, 0))
        self.deb_int = num_field(g, "검사 간격 (ms)", c["interval"], self._deb_save)
        self.deb_cd = num_field(g, "재실행 대기 (ms)", c["cooldown"], self._deb_save)
        ttk.Button(f, text="🧪 10초 동안 일치율 보기 (동작 안 함)", command=self._deb_test).pack(anchor="w", pady=8)
        self._deb_labels()

    def _deb_labels(self):
        for i, (_on, _thr, _s, lbl) in enumerate(self.deb_rows):
            d = self.cfg["debuff"]["items"][i]
            lbl.config(text=f"{action_text(d.get('action'))} × {d.get('times', 1)}회")

    def _deb_save(self, *_):
        with self.lock:
            c = self.cfg["debuff"]
            c["enabled"] = self.deb_on.get()
            for i, (on, thr, _s, _l) in enumerate(self.deb_rows):
                c["items"][i]["on"] = on.get()
                c["items"][i]["thr"] = int_of(thr, c["items"][i].get("thr", 70), 50, 99)
            for a, (on, ents) in zip(c["areas"], self.area_vars):
                a["on"] = on.get()
                for k, e in zip(("x1", "y1", "x2", "y2"), ents):
                    a[k] = int_of(e, round(a[k] * 100), 0, 100) / 100
            c["interval"] = int_of(self.deb_int, 300, 100)
            c["cooldown"] = int_of(self.deb_cd, 3000, 300)
        self.save()

    def _deb_act(self, i):
        d = self.cfg["debuff"]["items"][i]
        act = ask_action(self, f"{d['name']} 걸리면 실행할 동작", d)
        if act is None:
            return
        with self.lock:
            d.update(act)
        self.save(); self._deb_labels()

    def _deb_test(self):
        if not winio.is_window(self.engine.hwnd):
            messagebox.showwarning(APP, "게임 창을 먼저 고르세요 (설정 탭).")
            return
        self.engine.debuff_test_until = time.monotonic() + 10
        self.pick_lbl.config(text="🧪 10초 동안 일치율을 표시합니다 (아무것도 누르지 않음)")
        self.root.after(10_000, lambda: self.pick_lbl.config(text=""))

    # ===== 설정 =====
    def _tab_settings(self, nb):
        f = ttk.Frame(nb, padding=12)
        nb.add(f, text="설정")
        ttk.Label(f, text="게임 창").pack(anchor="w")
        row = ttk.Frame(f)
        row.pack(fill="x", pady=(2, 4))
        self.win_cb = ttk.Combobox(row, width=60)
        self.win_cb.pack(side="left", fill="x", expand=True)
        self.win_cb.set(self.cfg.get("window", ""))
        self.win_cb.bind("<<ComboboxSelected>>", self._win_pick)
        self.win_cb.bind("<FocusOut>", self._win_pick)
        ttk.Button(row, text="새로고침", command=self._win_list).pack(side="left", padx=6)
        ttk.Label(f, text="리니지 클래식을 실행한 뒤 '새로고침'을 누르고 목록에서 게임 창을 고르세요. 제목 일부만 적어도 됩니다.",
                  style="Sub.TLabel", wraplength=640).pack(anchor="w", pady=(0, 12))
        self.gap = num_field(f, "동작 사이 최소 간격 (ms)", self.cfg.get("tap_gap", 150), self._set_save, pack="top")
        self.restore = tk.BooleanVar(value=self.cfg.get("restore_cursor", True))
        ttk.Checkbutton(f, text="클릭한 뒤 마우스를 원래 자리로 되돌리기", variable=self.restore, command=self._set_save).pack(anchor="w", pady=4)
        self.sound = tk.BooleanVar(value=self.cfg.get("sound", True))
        ttk.Checkbutton(f, text="감지되면 삐 소리", variable=self.sound, command=self._set_save).pack(anchor="w")
        ttk.Separator(f).pack(fill="x", pady=12)
        ttk.Label(f, text="안전장치: 게임 창이 맨 앞(활성)일 때만 클릭·키를 보냅니다. 다른 창을 보고 있으면 아무것도 하지 않아요.\n"
                          "게임을 관리자 권한으로 실행했다면 이 프로그램도 관리자 권한으로 실행돼야 입력이 전달됩니다 (기본으로 관리자 권한 요청).\n"
                          f"설정 저장 위치: {engine.CFG_PATH}", style="Sub.TLabel", wraplength=640, justify="left").pack(anchor="w")
        self._win_list(select_game=not self.cfg.get("window"))

    def _win_list(self, select_game=False):
        titles = sorted({t for _h, t in winio.list_windows()})
        self.win_cb["values"] = titles
        if select_game:
            g = next((t for t in titles if "리니지" in t or "lineage" in t.lower()), None)
            if g:
                self.win_cb.set(g)
                self._win_pick()

    def _win_pick(self, *_):
        with self.lock:
            self.cfg["window"] = self.win_cb.get().strip()
        self.engine.hwnd = winio.find_window(self.cfg["window"])
        self.save()

    def _set_save(self, *_):
        with self.lock:
            self.cfg["tap_gap"] = int_of(self.gap, 150, 50)
            self.cfg["restore_cursor"] = self.restore.get()
            self.cfg["sound"] = self.sound.get()
        self.save()

    # ---------- 주기적 화면 갱신 ----------
    def _tick(self):
        st = self.engine.state
        self.status.config(text=st.get("status", ""), foreground="#16A34A" if self.engine.running else "#6B7280")
        self._run_ui()
        sel = self.watch_tv.selection()
        self._watch_fill()
        if sel and self.watch_tv.exists(sel[0]):
            self.watch_tv.selection_set(sel)
        sc = st.get("debuff") or []
        for i, (_on, thr, lbl, _a) in enumerate(self.deb_rows):
            v = sc[i] if i < len(sc) else None
            if v is None or v < 0:
                lbl.config(text="지금 —")
            else:
                t = int_of(thr, 70)
                lbl.config(text=f"지금 {int(v * 100)}%{' ✓' if v * 100 >= t else ''}")
        self.root.after(400, self._tick)


# ---------- 작은 입력 창들 ----------
def int_of(w, default, lo=None, hi=None):
    try:
        v = int(float(w.get()))
    except Exception:
        v = default
    if lo is not None:
        v = max(lo, v)
    if hi is not None:
        v = min(hi, v)
    return v


def num_field(parent, label, value, on_change, pack="left"):
    fr = ttk.Frame(parent)
    fr.pack(side=pack if pack == "left" else None, anchor="w", padx=(0, 16), pady=2)
    ttk.Label(fr, text=label).pack(side="left")
    e = ttk.Entry(fr, width=8)
    e.insert(0, str(value))
    e.pack(side="left", padx=4)
    e.bind("<FocusOut>", on_change)
    e.bind("<Return>", on_change)
    return e


def ask_int(root, title, prompt, value, lo, hi):
    from tkinter import simpledialog
    return simpledialog.askinteger(title, prompt, initialvalue=value, minvalue=lo, maxvalue=hi, parent=root)


def ask_key(root, initial="F7"):
    win = tk.Toplevel(root)
    win.title("키 고르기")
    win.transient(root); win.grab_set()
    ttk.Label(win, text="누를 키", padding=10).pack()
    cb = ttk.Combobox(win, values=winio.KEY_NAMES, state="readonly", width=12)
    cb.set(initial)
    cb.pack(padx=20)
    out = {}
    ttk.Button(win, text="확인", command=lambda: (out.setdefault("k", cb.get()), win.destroy())).pack(pady=10)
    root.wait_window(win)
    return out.get("k")


def ask_action(app, title, cur=None):
    """동작(클릭 위치 또는 키) + 횟수·간격을 고르는 창. 취소하면 None"""
    root = app.root
    cur = cur or {}
    a = cur.get("action") or {}
    win = tk.Toplevel(root)
    win.title(title)
    win.transient(root)
    frm = ttk.Frame(win, padding=14)
    frm.pack(fill="both")
    ttk.Label(frm, text=title, font=("Malgun Gothic", 11, "bold")).pack(anchor="w", pady=(0, 8))
    kind = tk.StringVar(value=a.get("type", "key"))
    r1 = ttk.Frame(frm); r1.pack(fill="x", pady=2)
    ttk.Radiobutton(r1, text="키 누르기", variable=kind, value="key").pack(side="left")
    key = ttk.Combobox(r1, values=winio.KEY_NAMES, state="readonly", width=10)
    key.set(a.get("key", "F7")); key.pack(side="left", padx=8)
    r2 = ttk.Frame(frm); r2.pack(fill="x", pady=2)
    ttk.Radiobutton(r2, text="클릭", variable=kind, value="click").pack(side="left")
    pos = {"x": a.get("x"), "y": a.get("y")}
    pos_lbl = ttk.Label(r2, text=f"({pos['x']}, {pos['y']})" if pos["x"] is not None else "(위치 없음)")
    pos_lbl.pack(side="left", padx=8)

    def got(x, y):
        pos.update(x=x, y=y); kind.set("click")
        pos_lbl.config(text=f"({x}, {y})")
        win.deiconify(); win.lift()
    ttk.Button(r2, text="위치 잡기 (Ctrl+Alt+P)", command=lambda: app.pick(title, got)).pack(side="left")
    r3 = ttk.Frame(frm); r3.pack(fill="x", pady=(8, 2))
    ttk.Label(r3, text="횟수").pack(side="left")
    times = ttk.Spinbox(r3, from_=1, to=50, width=4); times.set(cur.get("times", 1)); times.pack(side="left", padx=4)
    ttk.Label(r3, text="간격 (ms)").pack(side="left", padx=(10, 0))
    delay = ttk.Entry(r3, width=7); delay.insert(0, str(cur.get("delay", 300))); delay.pack(side="left", padx=4)
    out = {}

    def ok():
        if kind.get() == "click" and pos["x"] is None:
            messagebox.showwarning(APP, "클릭할 위치를 먼저 잡으세요.", parent=win)
            return
        act = {"type": "key", "key": key.get()} if kind.get() == "key" else {"type": "click", "x": pos["x"], "y": pos["y"]}
        out["v"] = {"action": act, "times": int_of(times, 1, 1, 50), "delay": int_of(delay, 300, 100)}
        win.destroy()
    b = ttk.Frame(frm); b.pack(fill="x", pady=(12, 0))
    ttk.Button(b, text="확인", command=ok).pack(side="right")
    ttk.Button(b, text="취소", command=win.destroy).pack(side="right", padx=6)
    root.wait_window(win)
    return out.get("v")


def main():
    root = tk.Tk()
    app = App(root)
    if os.environ.get("DUDU_SMOKE"):          # 빌드 서버 점검용: 켜졌다가 2초 뒤 종료
        root.after(2000, app.quit)
    root.mainloop()


if __name__ == "__main__":
    main()
