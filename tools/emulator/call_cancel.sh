#!/usr/bin/env zsh
set -euo pipefail
ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
SERIAL="$("$ADB" devices | awk '$1 ~ /^emulator-[0-9]+$/ && $2 == "device" {print $1; exit}')"
if [[ -z "$SERIAL" ]]; then
  echo "Емулятор не знайдено." >&2
  exit 1
fi
NUMBER="${1:-+380671234567}"
"$ADB" -s "$SERIAL" emu gsm cancel "$NUMBER"
echo "Дзвінок від $NUMBER завершено з боку абонента"
