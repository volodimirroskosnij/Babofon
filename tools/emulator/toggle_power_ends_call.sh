#!/usr/bin/env zsh
set -euo pipefail
ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
SERIAL="$("$ADB" devices | awk '$1 ~ /^emulator-[0-9]+$/ && $2 == "device" {print $1; exit}')"
if [[ -z "$SERIAL" ]]; then
  echo "Емулятор не знайдено." >&2
  exit 1
fi
CUR="$("$ADB" -s "$SERIAL" shell settings get secure incall_power_button_behavior | tr -d '\r')"
if [[ "${1:-}" == "on" || ( -z "${1:-}" && "$CUR" != "2" ) ]]; then
  "$ADB" -s "$SERIAL" shell settings put secure incall_power_button_behavior 2
  echo "incall_power_button_behavior = 2 (Кнопка живлення завершує виклик: УВІМКНЕНО)"
else
  "$ADB" -s "$SERIAL" shell settings put secure incall_power_button_behavior 1
  echo "incall_power_button_behavior = 1 (Кнопка живлення завершує виклик: ВИМКНЕНО)"
fi
