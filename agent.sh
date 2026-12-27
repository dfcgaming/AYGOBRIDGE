#!/bin/sh
# Starts or stops the AygoBridge agent over adb: one phone process that runs the USB NCM link and
# the car screen together, so no computer is needed while driving. Start it once per boot (over a
# USB cable or wireless debugging); setsid and nohup keep it alive after adb disconnects and when
# the cable moves to the car. See README.md, "One press with no computer".
# Usage: ./agent.sh start [--allow-internet] [--minutes N] | stop | status   (ADB="adb -s SERIAL" picks one phone)
set -eu
adb=${ADB:-adb}
log=/data/local/tmp/aygobridge-agent.log
stop=/data/local/tmp/aygobridge-ncm.stop
kill="pkill -f 'local.aygobridge.[A]gent'"
action=${1:-status}
[ $# -gt 0 ] && shift
case "$action" in
start)
  for option in "$@"; do
    case "$option" in --allow-internet|--minutes|[0-9]*) ;; *) echo "Unknown option $option" >&2; exit 2;; esac
  done
  apk=$($adb shell pm path local.aygobridge | tr -d '\r' | sed -n 's/^package://p' | head -n 1)
  [ -n "$apk" ] || { echo "Install AygoBridge on the phone first" >&2; exit 1; }
  # An older copy would keep running the code from before an update.
  $adb shell "$kill; rm -f $stop; sleep 1"
  $adb shell "CLASSPATH='$apk' setsid nohup app_process / local.aygobridge.Agent $* >$log 2>&1 </dev/null &"
  echo "Started. Open AygoBridge on the phone, then plug into the car. Check: ./agent.sh status";;
stop) $adb shell "touch $stop; $kill" || true;;
status) $adb shell "cat $log";;
*) echo "Usage: $0 start [--allow-internet] [--minutes N] | stop | status" >&2; exit 2;;
esac
