#!/usr/bin/env bash
set -euo pipefail

PKG="com.comfyremote.app"
ACTIVITY="${PKG}/.MainActivity"
APK="app/build/outputs/apk/debug/app-debug.apk"
EVIDENCE="tools/qa-screens"
mkdir -p "$EVIDENCE"

adb wait-for-device
adb install -r "$APK"
adb logcat -c

check_alive() {
  local description="$1"
  local pid
  pid=$(adb shell pidof "$PKG" | tr -d '\r' || true)
  if [[ -z "$pid" ]]; then
    echo "FAIL: $description: Iris process not running" >&2
    exit 1
  fi
  adb exec-out screencap -p > "$EVIDENCE/$description.png"
  test -s "$EVIDENCE/$description.png"
  echo "PASS: $description; PID=$pid"
}

echo "QA step 1: fresh launcher cold start"
adb shell am start -W -n "$ACTIVITY"
sleep 4
check_alive "cold-start"

echo "QA step 2: force-stop process and relaunch from launcher"
adb shell am force-stop "$PKG"
adb shell am start -W -n "$ACTIVITY"
sleep 4
check_alive "after-force-stop"

echo "QA step 3: submit safe debug-only local smoke task"
adb shell am start -a com.comfyremote.app.QA_SMOKE -n "$ACTIVITY"
sleep 3
check_alive "smoke-task-submitted"
adb shell am force-stop "$PKG"
adb shell am start -W -n "$ACTIVITY"
sleep 4
check_alive "after-smoke-task-restart"

echo "QA step 4: disabled system animations"
adb shell settings put global animator_duration_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global window_animation_scale 0
adb shell am force-stop "$PKG"
adb shell am start -W -n "$ACTIVITY"
sleep 3
check_alive "animations-disabled"

echo "QA step 5: dark mode and large font cold start"
adb shell cmd uimode night yes
adb shell settings put system font_scale 1.3
adb shell am force-stop "$PKG"
adb shell am start -W -n "$ACTIVITY"
sleep 4
check_alive "dark-large-font"

echo "QA step 6: locked landscape cold start"
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
adb shell am force-stop "$PKG"
adb shell am start -W -n "$ACTIVITY"
sleep 4
check_alive "landscape"
adb shell settings put system user_rotation 0

adb logcat -d -s AndroidRuntime:E > "$EVIDENCE/android-runtime-errors.log"
if grep -q "Process: $PKG" "$EVIDENCE/android-runtime-errors.log"; then
  echo "FAIL: app fatal crash found in AndroidRuntime" >&2
  cat "$EVIDENCE/android-runtime-errors.log" >&2
  exit 1
fi

echo "QA step 7: verify real MP4 export and parallel audio mixing"
bash tools/qa_audio_mix_fixture.sh "$EVIDENCE"
echo "QA step 8: large gallery saves, progress, MediaStore publish and byte-for-byte integrity"
adb shell am instrument -w -r \
    -e class com.comfyremote.app.data.media.GalleryExporterInstrumentedTest \
    "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tee "$EVIDENCE/gallery-save-e2e.txt"
grep -Eq '^OK \(2 tests\)' "$EVIDENCE/gallery-save-e2e.txt" || {
  echo "FAIL: 16 MiB image / 48 MiB video gallery export verification failed" >&2
  exit 1
}

echo "QA step 9: refresh cloud model catalogues from the UI dispatcher"
adb shell am instrument -w -r \
    -e class com.comfyremote.app.data.cloud.CloudCatalogueInstrumentedTest \
    "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tee "$EVIDENCE/cloud-catalogue-e2e.txt"
grep -Eq '^OK \(1 test\)' "$EVIDENCE/cloud-catalogue-e2e.txt"

echo "QA step 10: pick workflow references from results and run a video prompt skill"
adb shell am instrument -w -r \
    -e class com.comfyremote.app.feature.generate.WorkflowInputInstrumentedTest \
    "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tee "$EVIDENCE/workflow-inputs.txt"
grep -Eq '^OK \(2 tests\)' "$EVIDENCE/workflow-inputs.txt"

echo "QA step 11: follow the setup guide, return to the key field and save"
adb shell am instrument -w -r \
    -e class com.comfyremote.app.feature.settings.SetupGuideInstrumentedTest \
    "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tee "$EVIDENCE/setup-guide.txt"

echo "QA step 12: verify prompt editing, reference picking, mock generation and result paging"
adb shell settings put secure show_ime_with_hard_keyboard 1
preview_fixtures=$(mktemp -d)
for orientation in landscape portrait; do
  dimensions=320x180
  if [[ "$orientation" == portrait ]]; then dimensions=180x320; fi
  fixture="qa-preview-$orientation.mp4"
  ffmpeg -hide_banner -loglevel error -y -f lavfi -i "testsrc2=size=$dimensions:rate=24" \
    -t 5 -c:v libx264 -pix_fmt yuv420p "$preview_fixtures/$fixture"
  adb push "$preview_fixtures/$fixture" "/data/local/tmp/$fixture"
  adb shell run-as "$PKG" cp "/data/local/tmp/$fixture" "files/$fixture"
done
rm -rf "$preview_fixtures"
recording_pid=""
finish_recording() {
  if [[ -z "$recording_pid" ]]; then return; fi
  adb shell 'pkill -INT -x screenrecord' || true
  wait "$recording_pid" || true
  recording_pid=""
  adb pull /sdcard/iris-daily-qa.mp4 "$EVIDENCE/daily-interactions.mp4" || true
}
if [[ "${IRIS_QA_PROFILE:-}" == api34-phone ]]; then
  adb shell cmd uimode night no
  adb shell settings put system font_scale 1.0
  adb shell settings put global animator_duration_scale 1
  adb shell settings put global transition_animation_scale 1
  adb shell settings put global window_animation_scale 1
  adb shell screenrecord --size 540x1110 --bit-rate 1500000 --time-limit 150 /sdcard/iris-daily-qa.mp4 &
  recording_pid=$!
  trap finish_recording EXIT
fi
adb shell am instrument -w -r \
    -e class com.comfyremote.app.feature.generate.DailyInteractionsInstrumentedTest \
    "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tee "$EVIDENCE/daily-interactions.txt"
finish_recording
if [[ "${IRIS_QA_PROFILE:-}" == api34-phone ]]; then
  for sample in light-classic light-liquid dark-classic dark-liquid; do
    adb exec-out run-as "$PKG" cat "files/qa-appearance-$sample.png" > "$EVIDENCE/appearance-$sample.png" || true
  done
fi
grep -Eq '^OK \(1 test\)' "$EVIDENCE/setup-guide.txt"
grep -Eq '^OK \(10 tests\)' "$EVIDENCE/daily-interactions.txt"

echo "PASS: emulator lifecycle, media export, cloud catalogue, setup guide and daily interactions"
