#!/bin/sh
# Runs AygoBridge's NCM helper on the phone over adb. See README.md, "USB network".
# Usage: ./ncm.sh start [--allow-internet] [--minutes N] | stop | status
set -eu
log=/data/local/tmp/aygobridge-ncm.log
stop=/data/local/tmp/aygobridge-ncm.stop
action=${1:-status}
[ $# -gt 0 ] && shift
case "$action" in
start)
  for option in "$@"; do
    case "$option" in --allow-internet|--minutes|[0-9]*) ;; *) echo "Unknown option $option" >&2; exit 2;; esac
  done
  apk=$(adb shell pm path local.aygobridge | tr -d '\r' | sed -n 's/^package://p' | head -n 1)
  [ -n "$apk" ] || { echo "Install AygoBridge on the phone first" >&2; exit 1; }
  # setsid and nohup keep the helper alive when the cable moves from the computer to the car.
  adb shell "CLASSPATH='$apk' setsid nohup app_process / local.aygobridge.NcmShare $* >$log 2>&1 </dev/null &"
  echo "Started. Move the cable to the car, or run: ./ncm.sh status";;
stop) adb shell "touch $stop";;
status) adb shell "cat $log";;
*) echo "Usage: $0 start [--allow-internet] [--minutes N] | stop | status" >&2; exit 2;;
esac
