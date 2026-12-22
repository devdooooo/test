import re, subprocess, sys, time, difflib, zipfile
import xml.etree.ElementTree as ET
app, old, new = sys.argv[1:4]
PK = f"com.devdooooo.{app}"; SVC = f"{PK}/{PK}.TapService"; bad = 0
def sh(*a, ok=False):
    r = subprocess.run(["adb", *a], capture_output=True, text=True)
    if r.returncode and not ok: print("ERR", a, r.stdout, r.stderr)
    return r.stdout
def check(name, c, extra=""):
    global bad; bad += not c; print("PASS" if c else "FAIL", app, name, extra, flush=True)
def dump():
    for _ in range(4):
        sh("shell", "uiautomator", "dump", "/sdcard/u.xml", ok=True)
        x = sh("shell", "cat", "/sdcard/u.xml", ok=True)
        try: return ET.fromstring(x[x.index("<?xml"):] if "<?xml" in x else x)
        except Exception: time.sleep(2)
    return ET.Element("none")
def texts(r): return [n.get("text") for n in r.iter("node") if n.get("text") and n.get("package") == PK]
def screens():
    sh("shell", "am", "force-stop", PK); time.sleep(1)
    # 강제 종료하면 접근성이 꺼지므로 다시 켬
    enable(); time.sleep(3)
    print(sh("shell", "am", "start", "-W", "-n", f"{PK}/{PK}.MainActivity")); time.sleep(6)
    out = {}
    r = dump(); print("  first screen:", texts(r)[:12])
    size = [int(v) for v in re.findall(r"\d+", sh("shell", "wm", "size"))[:2]]
    for tab in ["홈", "퍼플 버튼", "턴 설정" if app == "turnhunt" else "사냥 설정", "기록", "이미지"]:
        r = dump(); hit = [n for n in r.iter("node") if (n.get("text") or "").replace("\n", " ").endswith(tab) and n.get("package") == PK]
        if not hit: print("  tab not found", tab, texts(r)[:10]); out[tab] = []; continue
        n = max(hit, key=lambda n: int(re.findall(r"\d+", n.get("bounds"))[1]))
        a, b, c, d = map(int, re.findall(r"\d+", n.get("bounds")))
        sh("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2)); time.sleep(2)
        t = []
        for _ in range(7):
            t += [x for x in texts(dump()) if x not in t]
            sh("shell", "input", "swipe", str(size[0] // 2), str(int(size[1] * .7)), str(size[0] // 2), str(int(size[1] * .3)), "600"); time.sleep(1)
        out[tab] = t
    return out
def enable():
    sh("shell", "settings", "put", "secure", "enabled_accessibility_services", SVC)
    sh("shell", "settings", "put", "secure", "accessibility_enabled", "1")
def prefs():
    r = {}
    for f in sh("shell", "run-as", PK, "ls", "shared_prefs", ok=True).split(): r[f] = sh("shell", "run-as", PK, "cat", f"shared_prefs/{f}", ok=True)
    return r
def bound():
    d = sh("shell", "dumpsys", "activity", "services", PK)
    return ".TapService" in d and "ConnectionRecord" in d
sh("uninstall", PK, ok=True); sh("logcat", "-c")
print(sh("install", "-g", old)); a = screens(); check("old: service bound", bound()); pa = prefs(); print("  prefs", {k: len(v) for k, v in pa.items()})
print("  old counts", {k: len(v) for k, v in a.items()})
sh("shell", "am", "force-stop", PK, ok=True); enable(); time.sleep(3); pa = prefs()
o = sh("install", "-r", new); check("install over old", "Success" in o, o.strip()); time.sleep(8)
check("accessibility setting kept", SVC in sh("shell", "settings", "get", "secure", "enabled_accessibility_services"))
check("new: service rebound by itself", bound())
pb = prefs()
def kv(x): return {e.get("name"): (e.tag, e.get("value") or e.text) for e in ET.fromstring(x)} if x.strip() else {}
lost = {f: {k: (v, kv(pb.get(f, "")).get(k)) for k, v in kv(x).items() if kv(pb.get(f, "")).get(k) != v} for f, x in pa.items()}
check("settings kept", not any(lost.values()), str({k: v for k, v in lost.items() if v}))
b = screens(); check("new: service bound", bound())
for tab in a:
    d = [l for l in difflib.unified_diff(a[tab], b[tab], lineterm="", n=0) if not l.startswith(("---", "+++", "@@"))]
    check(f"tab '{tab}' has text", len(a[tab]) > 3, f"{len(a[tab])} vs {len(b[tab])} texts")
    print("   diff:", d[:40])
print("ICON", sh("shell", "cmd", "package", "resolve-activity", "--brief", "-c", "android.intent.category.LAUNCHER", PK).split())
log = sh("logcat", "-d"); fatal = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or ("AndroidRuntime" in l and "Error" in l) or "UnsatisfiedLink" in l]
own = [i for i, l in enumerate(log.splitlines()) if f"Process: {PK}" in l]
check("no crash", not own, "\n".join(log.splitlines()[own[0]-1:own[0]+15]) if own else "")
za, zb = [{i.filename: i.CRC for i in zipfile.ZipFile(p).infolist() if i.filename.startswith(("assets/", "lib/"))} for p in (old, new)]
check("images and libs identical", za == zb, f"{len(za)} files " + str([k for k in set(za) | set(zb) if za.get(k) != zb.get(k)][:10]))
print("RESULT", app, "bad =", bad); sys.exit(1 if bad else 0)
