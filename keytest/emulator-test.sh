#!/bin/bash
# 가상 폰에서 KeyServer 가 F1~F12, Alt+G 를 앞 화면에 넣는지 확인
set -e
adb install -r "$1"
adb shell pm grant com.devdooooo.keytest android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb logcat -c
adb shell am start -W -n com.devdooooo.keytest/.MainActivity
sleep 3
APK=$(adb shell pm path com.devdooooo.keytest | tr -d '\r' | sed 's/package://')
KEYS="F1 F2 F3 F4 F5 F6 F7 F8 F9 F10 F11 F12 ALTG"
printf '%s\n' $KEYS | adb shell "CLASSPATH=$APK app_process /system/bin com.devdooooo.keytest.KeyServer" | tee server.txt
sleep 1
adb logcat -d -s DuduKey | tee keys.txt
for i in $(seq 1 12); do
  grep -q "KEYCODE_F$i down alt=false" keys.txt && grep -q "KEYCODE_F$i up" keys.txt || { echo "::error::F$i 안 들어옴"; exit 1; }
done
grep -q "KEYCODE_G down alt=true" keys.txt || { echo "::error::Alt+G 안 들어옴"; exit 1; }
grep -q "KEYCODE_ALT_LEFT up" keys.txt || { echo "::error::Alt 가 눌린 채 남음"; exit 1; }
[ "$(grep -c '^OK ' server.txt)" = 13 ]
echo "::notice::키 13개 모두 들어옴 $(grep '^OK' server.txt | tr -d '\r' | tr '\n' ',')"
