"""윈도우 창 찾기, 화면 좌표, 마우스 클릭·키 입력 (Win32, ctypes)"""
import ctypes
import os
import time
from ctypes import wintypes

IS_WIN = os.name == "nt"

if IS_WIN:
    user32 = ctypes.WinDLL("user32", use_last_error=True)
    # 고해상도 화면에서 실제 픽셀 좌표를 쓰도록
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)
    except Exception:
        try:
            user32.SetProcessDPIAware()
        except Exception:
            pass
else:
    user32 = None


class RECT(ctypes.Structure):
    _fields_ = [("left", ctypes.c_long), ("top", ctypes.c_long), ("right", ctypes.c_long), ("bottom", ctypes.c_long)]


class POINT(ctypes.Structure):
    _fields_ = [("x", ctypes.c_long), ("y", ctypes.c_long)]


# ---------- 창 ----------
def list_windows():
    """보이는 창 목록 [(hwnd, 제목)]"""
    if not IS_WIN:
        return []
    out = []
    proto = ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)

    def cb(hwnd, _lp):
        if user32.IsWindowVisible(hwnd):
            n = user32.GetWindowTextLengthW(hwnd)
            if n:
                buf = ctypes.create_unicode_buffer(n + 1)
                user32.GetWindowTextW(hwnd, buf, n + 1)
                if buf.value.strip():
                    out.append((hwnd, buf.value))
        return True

    user32.EnumWindows(proto(cb), 0)
    return out


def find_window(title_part):
    if not title_part:
        return None
    for hwnd, t in list_windows():
        if title_part.lower() in t.lower():
            return hwnd
    return None


def is_window(hwnd):
    return bool(IS_WIN and hwnd and user32.IsWindow(hwnd))


def is_foreground(hwnd):
    return bool(IS_WIN and hwnd and user32.GetForegroundWindow() == hwnd)


def is_minimized(hwnd):
    return bool(IS_WIN and hwnd and user32.IsIconic(hwnd))


def client_rect(hwnd):
    """게임 화면(창 테두리 제외) 영역의 화면 좌표: (left, top, width, height)"""
    r = RECT()
    user32.GetClientRect(hwnd, ctypes.byref(r))
    p = POINT(0, 0)
    user32.ClientToScreen(hwnd, ctypes.byref(p))
    return p.x, p.y, r.right - r.left, r.bottom - r.top


def cursor_pos():
    p = POINT()
    user32.GetCursorPos(ctypes.byref(p))
    return p.x, p.y


# ---------- 입력 (SendInput) ----------
ULONG_PTR = ctypes.c_size_t


class MOUSEINPUT(ctypes.Structure):
    _fields_ = [("dx", ctypes.c_long), ("dy", ctypes.c_long), ("mouseData", wintypes.DWORD),
                ("dwFlags", wintypes.DWORD), ("time", wintypes.DWORD), ("dwExtraInfo", ULONG_PTR)]


class KEYBDINPUT(ctypes.Structure):
    _fields_ = [("wVk", wintypes.WORD), ("wScan", wintypes.WORD), ("dwFlags", wintypes.DWORD),
                ("time", wintypes.DWORD), ("dwExtraInfo", ULONG_PTR)]


class HARDWAREINPUT(ctypes.Structure):
    _fields_ = [("uMsg", wintypes.DWORD), ("wParamL", wintypes.WORD), ("wParamH", wintypes.WORD)]


class _INPUTUNION(ctypes.Union):
    _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT), ("hi", HARDWAREINPUT)]


class INPUT(ctypes.Structure):
    _anonymous_ = ("u",)
    _fields_ = [("type", wintypes.DWORD), ("u", _INPUTUNION)]


INPUT_MOUSE, INPUT_KEYBOARD = 0, 1
MOUSEEVENTF_MOVE, MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP = 0x0001, 0x0002, 0x0004
MOUSEEVENTF_ABSOLUTE, MOUSEEVENTF_VIRTUALDESK = 0x8000, 0x4000
KEYEVENTF_KEYUP, KEYEVENTF_SCANCODE, KEYEVENTF_EXTENDEDKEY = 0x0002, 0x0008, 0x0001
SM_XVIRTUALSCREEN, SM_YVIRTUALSCREEN, SM_CXVIRTUALSCREEN, SM_CYVIRTUALSCREEN = 76, 77, 78, 79


def _send(*inputs):
    arr = (INPUT * len(inputs))(*inputs)
    user32.SendInput(len(inputs), arr, ctypes.sizeof(INPUT))


def _mouse(flags, x=0, y=0):
    i = INPUT(type=INPUT_MOUSE)
    i.mi = MOUSEINPUT(x, y, 0, flags, 0, 0)
    return i


def _abs(x, y):
    vx, vy = user32.GetSystemMetrics(SM_XVIRTUALSCREEN), user32.GetSystemMetrics(SM_YVIRTUALSCREEN)
    vw, vh = user32.GetSystemMetrics(SM_CXVIRTUALSCREEN), user32.GetSystemMetrics(SM_CYVIRTUALSCREEN)
    return int((x - vx) * 65535 / max(vw - 1, 1)), int((y - vy) * 65535 / max(vh - 1, 1))


def click(x, y, restore=True):
    """화면 좌표 (x, y) 를 왼쪽 클릭. restore=True 면 원래 마우스 위치로 되돌림"""
    old = cursor_pos() if restore else None
    ax, ay = _abs(x, y)
    move = MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK
    _send(_mouse(move, ax, ay))
    time.sleep(0.02)
    _send(_mouse(MOUSEEVENTF_LEFTDOWN))
    time.sleep(0.04)
    _send(_mouse(MOUSEEVENTF_LEFTUP))
    if old:
        time.sleep(0.02)
        ox, oy = _abs(*old)
        _send(_mouse(move, ox, oy))


# 키 이름 → 가상 키 코드
VK = {f"F{i}": 0x6F + i for i in range(1, 13)}
VK.update({str(i): 0x30 + i for i in range(10)})
VK.update({chr(c): c for c in range(ord("A"), ord("Z") + 1)})
VK.update({"Space": 0x20, "Enter": 0x0D, "Esc": 0x1B, "Tab": 0x09,
           "Insert": 0x2D, "Delete": 0x2E, "Home": 0x24, "End": 0x23, "PageUp": 0x21, "PageDown": 0x22})
EXTENDED = {0x2D, 0x2E, 0x24, 0x23, 0x21, 0x22}
KEY_NAMES = [f"F{i}" for i in range(1, 13)] + [str(i) for i in range(10)] + \
    [chr(c) for c in range(ord("A"), ord("Z") + 1)] + ["Space", "Enter", "Esc", "Tab", "Insert", "Delete", "Home", "End", "PageUp", "PageDown"]


def press_key(name):
    """키 한 번 누르기 (게임이 읽을 수 있게 스캔 코드로 보냄)"""
    vk = VK.get(name)
    if vk is None:
        return
    sc = user32.MapVirtualKeyW(vk, 0)
    ext = KEYEVENTF_EXTENDEDKEY if vk in EXTENDED else 0
    down = INPUT(type=INPUT_KEYBOARD)
    down.ki = KEYBDINPUT(0, sc, KEYEVENTF_SCANCODE | ext, 0, 0)
    up = INPUT(type=INPUT_KEYBOARD)
    up.ki = KEYBDINPUT(0, sc, KEYEVENTF_SCANCODE | KEYEVENTF_KEYUP | ext, 0, 0)
    _send(down)
    time.sleep(0.04)
    _send(up)
