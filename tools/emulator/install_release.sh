#!/usr/bin/env zsh
set -euo pipefail
ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
ROOT_DIR="$(cd "$(dirname "$0")/../.." && pwd)"
APK="${1:-$ROOT_DIR/app/build/outputs/apk/release/app-release.apk}"
PKG="com.babofon.app"
SERIAL="$("$ADB" devices | awk '$1 ~ /^emulator-[0-9]+$/ && $2 == "device" {print $1; exit}')"
if [[ -z "$SERIAL" ]]; then
  echo "Емулятор не знайдено." >&2
  exit 1
fi
if [[ ! -f "$APK" ]]; then
  echo "APK не знайдено: $APK" >&2
  exit 1
fi
if ! "$ADB" -s "$SERIAL" install -r -g "$APK"; then
  "$ADB" -s "$SERIAL" uninstall "$PKG" >/dev/null 2>&1 || true
  "$ADB" -s "$SERIAL" install -g "$APK"
fi
for perm in \
  android.permission.CALL_PHONE \
  android.permission.READ_PHONE_STATE \
  android.permission.READ_PHONE_NUMBERS \
  android.permission.ANSWER_PHONE_CALLS \
  android.permission.READ_CONTACTS \
  android.permission.WRITE_CONTACTS \
  android.permission.GET_ACCOUNTS \
  android.permission.READ_CALL_LOG \
  android.permission.WRITE_CALL_LOG \
  android.permission.READ_SMS \
  android.permission.SEND_SMS \
  android.permission.RECEIVE_SMS \
  android.permission.POST_NOTIFICATIONS \
  android.permission.BLUETOOTH_CONNECT; do
  "$ADB" -s "$SERIAL" shell pm grant "$PKG" "$perm" >/dev/null 2>&1 || true
done
"$ADB" -s "$SERIAL" shell cmd role add-role-holder android.app.role.DIALER "$PKG" >/dev/null 2>&1 || true
"$ADB" -s "$SERIAL" shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
"$ADB" -s "$SERIAL" shell telecom set-default-dialer "$PKG" >/dev/null 2>&1 || true
"$ADB" -s "$SERIAL" shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
echo "Встановлено й запущено $PKG на $SERIAL"
