#!/bin/sh
# Starts or stops the helper that opens apps on the car screen, over adb. See README.md, "Apps on the car screen".
# Usage: ./screen.sh start | stop | status     (ADB="adb -s SERIAL" picks one phone)
set -eu
adb=${ADB:-adb}
log=/data/local/tmp/aygobridge-screen.log
stop="pkill -f 'local.aygobridge.[A]ppScreen'"
case "${1:-status}" in
start)
  apk=$($adb shell pm path local.aygobridge | tr -d '\r' | sed -n 's/^package://p' | head -n 1)
  [ -n "$apk" ] || { echo "Install AygoBridge on the phone first" >&2; exit 1; }
  # An older copy would keep running the code from before an update.
  $adb shell "$stop; sleep 1"
  $adb shell "CLASSPATH='$apk' setsid nohup app_process / local.aygobridge.AppScreen >$log 2>&1 </dev/null &"
  echo "Started. Open AygoBridge on the phone, then run: ./screen.sh status";;
stop) $adb shell "$stop" || true;;
status) $adb shell "cat $log";;
*) echo "Usage: $0 start | stop | status" >&2; exit 2;;
esac
