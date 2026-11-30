#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
# the platform runner can exit zero on assertion failures, so require its explicit PASS summary.
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest "$@"
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
calendar_test_output=$(adb shell am instrument -w com.ben.perpetualcalendar.test/com.ben.perpetualcalendar.CalendarInstrumentation)
printf '%s\n' "$calendar_test_output"
if ! printf '%s\n' "$calendar_test_output" | grep -Eq '^PASS [0-9]+ checks'; then
    exit 1
fi
