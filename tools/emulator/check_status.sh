#!/usr/bin/env zsh
set -euo pipefail
ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
SERIAL="$("$ADB" devices | awk '$1 ~ /^emulator-[0-9]+$/ && $2 == "device" {print $1; exit}')"
if [[ -z "$SERIAL" ]]; then
  echo "Емулятор не знайдено." >&2
  exit 1
fi
echo "=== Telecom calls ==="
"$ADB" -s "$SERIAL" shell dumpsys telecom | grep -m 5 -E "state=(RINGING|ACTIVE|HOLDING|DIALING)" || echo "Немає активних викликів"
echo "=== Babofon notifications ==="
"$ADB" -s "$SERIAL" shell dumpsys notification --noredact | grep -E "NotificationRecord.*com\.babofon\.app" || echo "Немає сповіщень Babofon"
echo "=== Power button ends call ==="
echo "incall_power_button_behavior=$("$ADB" -s "$SERIAL" shell settings get secure incall_power_button_behavior | tr -d '\r')"
