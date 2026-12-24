#!/bin/bash
# 가상 폰: 요정사냥 APK 안의 KeyServer 가 앞 화면에 키를 넣는지. 받는 쪽은 keytest 앱 (받은 키를 로그로 남김)
# 사용: keyserver_test.sh <ElfATS.apk> <DuduKeyTest.apk>
set -e
adb install -r "$2"; adb push "$1" /data/local/tmp/elf.apk
adb shell pm grant com.devdooooo.keytest android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb logcat -c
adb shell am start -W -n com.devdooooo.keytest/.MainActivity
sleep 3
i=0; for k in F1 F2 F3 F5 F6 F7 F8 F9 F10 F11 F12 ALTG X; do i=$((i+1)); echo "$i $k"; done |
  adb shell "CLASSPATH=/data/local/tmp/elf.apk app_process /system/bin com.devdooooo.hunt.KeyServer" | tr -d '\r' | tee server.txt
sleep 1
adb logcat -d -s DuduKey > keys.txt; cat keys.txt
for n in 1 2 3 5 6 7 8 9 10 11 12; do grep -q "KEYCODE_F$n down alt=false" keys.txt || { echo "::error::F$n 안 들어옴"; exit 1; }; done
grep -q "KEYCODE_G down alt=true" keys.txt && grep -q "KEYCODE_ALT_LEFT up" keys.txt || { echo "::error::Alt+G 안 들어옴"; exit 1; }
[ "$(grep -c '^OK ' server.txt)" = 12 ] && grep -q '^ERR 13 ' server.txt
echo "::notice::KeyServer 키 12개 확인"
