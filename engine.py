"""두두 오토클릭커 PC — 설정 저장과 감지·실행 엔진 (화면 없이 동작)"""
import copy
import json
import os
import sys
import threading
import time

import cv2
import numpy as np

import winio

BASE = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
CFG_DIR = os.path.join(os.environ.get("APPDATA", os.path.expanduser("~")), "DuduPC")
CFG_PATH = os.path.join(CFG_DIR, "config.json")

DEBUFFS = [("silence", "사일런스", 70), ("curse_paralyze", "커스 패럴라이즈", 82), ("decay_potion", "디케이 포션", 70)]

DEFAULT = {
    "window": "",                     # 게임 창 제목 일부
    "tap_gap": 150,                   # 동작 사이 최소 간격 (ms)
    "restore_cursor": True,           # 클릭 후 마우스를 원래 자리로
    "sound": True,                    # 감지 시 삐 소리
    "auto": {"enabled": False, "items": []},              # {"action":{...}, "ms":1000}
    "watch": {"enabled": False, "interval": 200, "cooldown": 1000, "items": []},  # {"x","y","on","action","times","delay"}
    "debuff": {
        "enabled": False, "interval": 300, "cooldown": 3000,
        # 게임 화면 크기에 대한 비율 (창 크기가 바뀌어도 맞음)
        "areas": [{"name": "위쪽 버프 줄", "on": True, "x1": 0.0, "y1": 0.0, "x2": 1.0, "y2": 0.07},
                  {"name": "오른쪽 줄", "on": True, "x1": 0.80, "y1": 0.05, "x2": 1.0, "y2": 0.78}],
        "items": [{"key": k, "name": n, "on": True, "thr": t, "action": None, "times": 1, "delay": 300} for k, n, t in DEBUFFS],
    },
}


def load_cfg():
    cfg = copy.deepcopy(DEFAULT)
    try:
        with open(CFG_PATH, encoding="utf-8") as f:
            saved = json.load(f)
        for k, v in saved.items():
            if isinstance(v, dict) and isinstance(cfg.get(k), dict):
                cfg[k].update(v)
            else:
                cfg[k] = v
    except Exception:
        pass
    return cfg


def save_cfg(cfg):
    os.makedirs(CFG_DIR, exist_ok=True)
    tmp = CFG_PATH + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(cfg, f, ensure_ascii=False, indent=1)
    os.replace(tmp, CFG_PATH)


def action_text(a):
    if not a:
        return "(없음)"
    if a.get("type") == "key":
        return f"키 {a.get('key')}"
    return f"클릭 ({a.get('x')}, {a.get('y')})"


def is_red(r, g, b):
    """빨강 계열 (안드로이드판과 같은 기준): R ≥ 50, R이 G·B보다 30 이상 큼"""
    return r >= 50 and r - max(g, b) >= 30


# ---------- 디버프 아이콘 비교 ----------
class DebuffMatcher:
    SCALES = (0.5, 0.6, 0.7, 0.8, 0.9, 1.0, 1.1, 1.2, 1.3)

    def __init__(self):
        self.tpl = []
        for key, _n, _t in DEBUFFS:
            path = os.path.join(BASE, "assets", "debuff", f"{key}.png")
            img = cv2.imdecode(np.fromfile(path, dtype=np.uint8), cv2.IMREAD_COLOR)
            lst = []
            for s in self.SCALES:
                t = cv2.resize(img, None, fx=s, fy=s, interpolation=cv2.INTER_AREA)
                m = int(min(t.shape[:2]) * 0.15)          # 가장자리(배경) 15% 제외
                lst.append(t[m:t.shape[0] - m, m:t.shape[1] - m].copy())
            self.tpl.append(lst)
        self.best_scale = [-1] * len(DEBUFFS)

    def scores(self, parts):
        """parts: 검색 영역 이미지(BGR) 목록 → 디버프별 최고 일치율 0~1"""
        out = []
        for i, lst in enumerate(self.tpl):
            def at(k):
                best = -1.0
                for p in parts:
                    t = lst[k]
                    if t.shape[0] > p.shape[0] or t.shape[1] > p.shape[1]:
                        continue
                    best = max(best, float(cv2.minMaxLoc(cv2.matchTemplate(p, t, cv2.TM_CCOEFF_NORMED))[1]))
                return best
            k0 = self.best_scale[i]
            if k0 >= 0:
                v = at(k0)
                if v >= 0.8:
                    out.append(v)
                    continue
            best = -1.0
            for k in range(len(self.SCALES)):
                v = at(k)
                if v > best:
                    best = v
                    if v >= 0.8:
                        self.best_scale[i] = k
            out.append(best)
        return out


def area_rects(cfg, w, h):
    rs = []
    for a in cfg["debuff"]["areas"]:
        if not a.get("on", True):
            continue
        x1, x2 = sorted((a["x1"], a["x2"]))
        y1, y2 = sorted((a["y1"], a["y2"]))
        r = (int(x1 * w), int(y1 * h), int(x2 * w), int(y2 * h))
        if r[2] - r[0] >= 20 and r[3] - r[1] >= 20:
            rs.append(r)
    return rs


# ---------- 엔진 ----------
class Engine:
    """백그라운드 스레드: 게임 창이 맨 앞(활성)일 때만 입력을 보냄"""

    def __init__(self, get_cfg):
        self.get_cfg = get_cfg
        self.running = False
        self.hwnd = None
        self.state = {"status": "", "colors": [], "debuff": [None] * len(DEBUFFS)}
        self.debuff_test_until = 0
        self._stop = False
        self._matcher = None
        self._lock = threading.Lock()
        self.thread = threading.Thread(target=self._loop, daemon=True)

    def start_thread(self):
        self.thread.start()

    def shutdown(self):
        self._stop = True

    # ---- 동작 실행 ----
    def _do(self, action, cfg):
        if not action or not winio.is_foreground(self.hwnd):
            return
        if action.get("type") == "key":
            winio.press_key(action.get("key"))
        else:
            cx, cy, _w, _h = winio.client_rect(self.hwnd)
            winio.click(cx + int(action["x"]), cy + int(action["y"]), restore=cfg.get("restore_cursor", True))
        self._last_input = time.monotonic()

    def _event(self, action, times, delay, cfg):
        """감지 이벤트: 정한 횟수만큼 반복 (오토클릭보다 우선)"""
        if cfg.get("sound", True):
            try:
                import winsound
                winsound.Beep(1500, 120)
            except Exception:
                pass
        for i in range(max(1, min(int(times or 1), 50))):
            if not self.running:
                break
            self._do(action, cfg)
            time.sleep(max(int(delay or 300), 100) / 1000)

    # ---- 화면 읽기 ----
    def _grab(self, sct):
        x, y, w, h = winio.client_rect(self.hwnd)
        if w <= 0 or h <= 0:
            return None
        img = np.asarray(sct.grab({"left": x, "top": y, "width": w, "height": h}))
        return cv2.cvtColor(img, cv2.COLOR_BGRA2BGR)

    def _loop(self):
        import mss
        sct = mss.mss()
        next_due = {}
        self._last_input = 0
        last_watch = last_debuff = 0
        red_seen, miss, watch_fired = {}, {}, {}
        hits = [0] * len(DEBUFFS)
        deb_fired = [0] * len(DEBUFFS)
        while not self._stop:
            time.sleep(0.05)
            cfg = self.get_cfg()
            now = time.monotonic()
            if not winio.is_window(self.hwnd):
                self.hwnd = winio.find_window(cfg.get("window", ""))
                self.state["status"] = "게임 창을 찾지 못함 — 설정 탭에서 창을 고르세요" if not self.hwnd else ""
                continue
            fg = winio.is_foreground(self.hwnd)
            if winio.is_minimized(self.hwnd):
                self.state["status"] = "게임 창이 최소화되어 있음"
                continue
            self.state["status"] = ("실행 중" if self.running else "정지") + ("" if fg else " · 게임 창이 맨 앞이 아니라 입력 안 함")
            test = now < self.debuff_test_until
            try:
                # ---- HP 색감지 ----
                wc = cfg["watch"]
                if wc["items"] and now - last_watch >= max(wc.get("interval", 200), 50) / 1000 and (wc["enabled"] or not self.running):
                    last_watch = now
                    frame = self._grab(sct)
                    if frame is not None:
                        cols = []
                        for i, w in enumerate(wc["items"]):
                            x, y = int(w["x"]), int(w["y"])
                            if not (0 <= x < frame.shape[1] and 0 <= y < frame.shape[0]):
                                cols.append(None)
                                continue
                            b, g, r = (int(v) for v in frame[y, x])
                            red = is_red(r, g, b)
                            cols.append((r, g, b, red))
                            if red:
                                red_seen[i], miss[i] = True, 0
                            else:
                                miss[i] = miss.get(i, 0) + 1
                            if (self.running and fg and wc["enabled"] and w.get("on", True) and red_seen.get(i)
                                    and miss.get(i) == 2 and now - watch_fired.get(i, 0) >= wc.get("cooldown", 1000) / 1000):
                                watch_fired[i] = now
                                red_seen[i] = False
                                self._event(w.get("action"), w.get("times", 1), w.get("delay", 300), cfg)
                        self.state["colors"] = cols

                # ---- 디버프 감지 ----
                dc = cfg["debuff"]
                if (test or (self.running and dc["enabled"])) and now - last_debuff >= max(dc.get("interval", 300), 100) / 1000:
                    last_debuff = now
                    if self._matcher is None:
                        self._matcher = DebuffMatcher()
                    frame = self._grab(sct)
                    if frame is not None:
                        h, w = frame.shape[:2]
                        parts = [frame[r[1]:r[3], r[0]:r[2]] for r in area_rects(cfg, w, h)]
                        sc = self._matcher.scores(parts) if parts else [-1.0] * len(DEBUFFS)
                        self.state["debuff"] = sc
                        if not test and self.running and fg:
                            for i, d in enumerate(dc["items"]):
                                if d.get("on", True) and sc[i] * 100 >= d.get("thr", 70):
                                    hits[i] += 1
                                else:
                                    hits[i] = 0
                                if hits[i] >= 2 and d.get("action") and now - deb_fired[i] >= dc.get("cooldown", 3000) / 1000:
                                    deb_fired[i] = now
                                    self._event(d["action"], d.get("times", 1), d.get("delay", 300), cfg)
                                    break

                # ---- 오토클릭 ----
                ac = cfg["auto"]
                if self.running and fg and ac["enabled"] and now - self._last_input >= cfg.get("tap_gap", 150) / 1000:
                    for i, it in enumerate(ac["items"]):
                        if now >= next_due.get(i, 0):
                            self._do(it.get("action"), cfg)
                            next_due[i] = now + max(int(it.get("ms", 1000)), 100) / 1000
                            break
                if not self.running:
                    next_due.clear()
            except Exception as e:  # 한 번의 오류로 멈추지 않게
                self.state["status"] = f"오류: {e}"
