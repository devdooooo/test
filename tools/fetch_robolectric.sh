#!/bin/bash
# Robolectric 시험이 쓰는 안드로이드 파일을 미리 받아 둔다. (빌드 중 내려받기가 한 번 끊기면 시험 전체가 실패하던 문제)
# 받아 둔 파일은 ~/.m2 에 있고, Robolectric 은 그 파일이 있으면 다시 받지 않는다.
# ⚠ Robolectric 버전이나 시험의 @Config(sdk = …) 를 바꾸면 아래 VERSIONS 도 바꾼다. 안 바꾸면 예전처럼 시험 중에 받는다.
set -u
VERSIONS="14-robolectric-10818077-i7 15-robolectric-12650502-i7"
NAME=android-all-instrumented
ROOT="${1:-$HOME/.m2/repository}/org/robolectric/$NAME"
SITES="https://repo1.maven.org/maven2 https://maven-central.storage-download.googleapis.com/maven2"

ok() { # 받은 파일이 sha512 와 맞는지
  [ -s "$1" ] && [ -s "$1.sha512" ] && [ "$(sha512sum < "$1" | cut -d' ' -f1)" = "$(tr -d ' \r\n' < "$1.sha512" | cut -c1-128)" ]
}

bad=0
for v in $VERSIONS; do
  mkdir -p "$ROOT/$v"
  for ext in pom jar; do
    f="$NAME-$v.$ext"; out="$ROOT/$v/$f"
    for try in 1 2 3 4 5 6; do
      ok "$out" && break
      set -- $SITES; [ $((try % 2)) = 0 ] && shift   # 두 곳을 번갈아 시도
      url="$1/org/robolectric/$NAME/$v/$f"
      [ "$try" -gt 1 ] && sleep $((try * 5))
      rm -f "$out" "$out.sha512"
      curl -fsSL --connect-timeout 20 --max-time 300 -o "$out.sha512" "$url.sha512" &&
        curl -fsSL --connect-timeout 20 --max-time 300 -o "$out" "$url" || echo "다시 시도 $try: $f"
    done
    if ok "$out"; then echo "준비됨: $f"; else rm -f "$out" "$out.sha512"; echo "::warning::$f 를 미리 받지 못함"; bad=1; fi
  done
done
exit $bad
