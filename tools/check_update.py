"""새 APK 가 지금 배포 중인 APK 위에 그대로 업데이트되는지 확인. 하나라도 다르면 실패 → 릴리즈되지 않음.
사용: python3 tools/check_update.py <배포 중.apk> <새.apk>   (ANDROID_HOME 필요)
"""
import glob, os, re, subprocess, sys

BT = sorted(glob.glob(os.environ["ANDROID_HOME"] + "/build-tools/*"), key=lambda p: [int(x) for x in re.findall(r"\d+", os.path.basename(p))])[-1]


def run(*a):
    return subprocess.run(a, check=True, capture_output=True, text=True).stdout


def info(apk):
    b = run(f"{BT}/aapt2", "dump", "badging", apk)
    m = run(f"{BT}/aapt2", "dump", "xmltree", "--file", "AndroidManifest.xml", apk)
    parts, icons, tag = [], [], ""
    for line in m.splitlines():
        if e := re.search(r"E: ([\w-]+)", line):
            tag = e[1]
        elif (a := re.search(r'android:(name|authorities)\(\w+\)="([^"]+)"', line)) and tag in ("activity", "activity-alias", "service", "provider"):
            parts.append((tag, a[1], a[2]))
        elif tag == "category" and "android.intent.category.LAUNCHER" in line:
            icons.append([n for _, k, n in parts if k == "name"][-1])   # 바로 위 activity(-alias)
    return {
        "패키지": re.search(r"package: name='([^']+)'", b)[1],
        "빌드 번호": int(re.search(r"versionCode='(\d+)'", b)[1]),
        "버전": re.search(r"versionName='([^']+)'", b)[1],
        "앱 이름": re.search(r"application-label:'([^']+)'", b)[1],
        "최소 안드로이드": re.search(r"(?:minSdkVersion|sdkVersion):'(\d+)'", b)[1],
        "대상 안드로이드": re.search(r"targetSdkVersion:'(\d+)'", b)[1],
        "아이콘 이름": icons,
        "권한": sorted(set(re.findall(r"uses-permission: name='([^']+)'", b))),
        "지원 기기": re.findall(r"native-code: (.+)", b),
        "접근성 서비스": [n for t, k, n in parts if t == "service" and n.endswith("TapService")],
        "파일 공유 주소": sorted(n for t, k, n in parts if t == "provider" and k == "authorities"),
        "서명": sorted(re.findall(r"certificate SHA-256 digest: (\w+)", run(f"{BT}/apksigner", "verify", "--print-certs", apk))),
    }


old, new = info(sys.argv[1]), info(sys.argv[2])
bad = 0
for k in old:
    if k == "버전":
        ok = True
    elif k == "빌드 번호":
        ok = new[k] > old[k]
    elif (
        k == "앱 이름"
        and old["패키지"] == new["패키지"] == "com.devdooooo.elfats"
        and old[k] == "두두 요정사냥"
        and new[k] == "두두 ATS 매니저"
    ):
        ok = True
    elif k == "권한":
        # 없어지면 안 되고, 새로 생기는 것은 우리 앱끼리 쓰는 권한이나 아래 '안전한 표준 권한'만
        #  (ACCESS_NETWORK_STATE: 와이파이 연결 여부 확인용. 설치 때 자동 허용되고 사용자에게 묻지 않음, 2026-12-23 추가)
        SAFE_NEW = {"android.permission.ACCESS_NETWORK_STATE"}
        ok = not set(old[k]) - set(new[k]) and all(p.startswith("com.devdooooo.") or p in SAFE_NEW for p in set(new[k]) - set(old[k]))
    else:
        ok = bool(old[k]) and new[k] == old[k]
    bad += not ok
    print(f"{'✓' if ok else '✗'} {k}: {old[k]}" + ("" if old[k] == new[k] else f" → {new[k]}"))
    if not ok:
        print(f"::error::업데이트 확인 실패 — {k}: {old[k]} → {new[k]}")
sys.exit(1 if bad else 0)
