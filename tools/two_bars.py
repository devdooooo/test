import re, subprocess, time, sys
def sh(*a): return subprocess.run(["adb", *a], capture_output=True, text=True).stdout
P = {a: f"com.devdooooo.{a}" for a in ("turnhunt", "elfats")}; bad = 0
def bars():
    d = sh("shell", "dumpsys", "window", "windows"); r = {}
    for b in re.split(r"\n  Window #", d)[1:]:
        for a, p in P.items():
            if re.search(r"ty=ACCESSIBILITY_OVERLAY", b) and (f"package={p} " in b or f"package={p}\n" in b):
                r.setdefault(a, []).append("isVisible=true" in b or ("mHasSurface=true" in b and "mViewVisibility=0x0" in b))
    return {a: sum(v) for a, v in r.items()}
def debug():
    print("DBG prefs", sh("shell", "run-as", P["turnhunt"], "cat", "shared_prefs/cfg.xml")[:300].replace("\n", " "))
    for b in re.split(r"\n  Window #", sh("shell", "dumpsys", "window", "windows")):
        if "devdooooo" in b[:900]: print("DBG win", " ".join(b[:900].split()))
    print("DBG acc", " ".join(sh("shell", "dumpsys", "accessibility")[:1500].split()))
    print("DBG log", [l for l in sh("logcat", "-d").splitlines() if "devdooooo" in l][-15:], flush=True)
def check(n, want):
    global bad; time.sleep(5); got = {a: c for a, c in bars().items() if c}; ok = got == want; bad += not ok
    print("PASS" if ok else "FAIL", n, got, "want", want, flush=True)
    if not ok and not globals().get("dbg"): globals()["dbg"] = 1; debug()
def enable(*a): sh("shell", "settings", "put", "secure", "enabled_accessibility_services", ":".join(f"{P[x]}/{P[x]}.TapService" for x in a)); sh("shell", "settings", "put", "secure", "accessibility_enabled", "1")
def prefs(a):
    x = '<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><boolean name="purpleOnly" value="false" /></map>'
    subprocess.run(["adb", "shell", f"run-as {P[a]} sh -c 'mkdir -p shared_prefs; cat > shared_prefs/cfg.xml'"], input=x, text=True)
def opn(a): sh("shell", "am", "start", "-W", "-n", f"{P[a]}/{P[a]}.MainActivity"); time.sleep(4); sh("shell", "input", "keyevent", "3")
def go(tag, d, one):
    for a, f in (("turnhunt", "TurnHunt"), ("elfats", "ElfATS")):
        sh("uninstall", P[a]); print(tag, a, sh("install", "-g", f"{d}/{f}.apk").strip()); prefs(a)
    enable("turnhunt", "elfats"); time.sleep(8)
    opn("turnhunt"); check(f"{tag}: after opening turnhunt", {"turnhunt": 1} if one else {"turnhunt": 1, "elfats": 1})
    opn("elfats"); check(f"{tag}: after opening elfats", {"elfats": 1} if one else {"turnhunt": 1, "elfats": 1})
sh("logcat", "-c"); go("old", "old", False)
for f in ("TurnHunt", "ElfATS"): print("upgrade", f, sh("install", "-r", f"new/{f}.apk").strip())
time.sleep(10); check("upgraded: one bar", {"elfats": 1})
opn("turnhunt"); check("upgraded: opening turnhunt switches", {"turnhunt": 1})
for a in P: print(a, [l.strip() for l in sh("shell", "dumpsys", "package", P[a]).splitlines() if "permission.BAR" in l])
enable("elfats"); check("turnhunt accessibility off: elfats bar", {"elfats": 1})
enable("turnhunt", "elfats"); check("both on again: last used", {"turnhunt": 1})
log = sh("logcat", "-d").splitlines(); c = [i for i, l in enumerate(log) if "Process: com.devdooooo" in l]
print("FAIL crash " + "\n".join(log[c[0]:c[0] + 12]) if c else "PASS no crash"); bad += bool(c)
print("RESULT bad =", bad); sys.exit(1 if bad else 0)
