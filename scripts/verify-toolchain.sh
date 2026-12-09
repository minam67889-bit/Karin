#!/usr/bin/env bash
# Reports whether this machine can build Karin. Never pretends: a missing tool is a hard failure
# unless --report-only is passed (used by CI to collect diagnostics).
set -uo pipefail
report_only=0
[ "${1:-}" = "--report-only" ] && report_only=1

missing=0
check() { # name, command, hint
  if command -v "$2" >/dev/null 2>&1; then
    printf '  ok    %-10s %s\n' "$1" "$($2 ${3:-} 2>&1 | head -1)"
  else
    printf '  MISS  %-10s — %s\n' "$1" "$4"; missing=$((missing + 1))
  fi
}

echo "Karin toolchain check ($(uname -s) $(uname -m))"
check java   java  "-version"          "install JDK 17+"
check kotlinc kotlinc "-version"       "install Kotlin 2.1+(optional; Gradle provides it)"
check gradle gradle "--version"        "install Gradle 8.11+ or use the wrapper"
[ -f gradle/wrapper/gradle-wrapper.jar ] && echo "  ok    wrapper    gradle/wrapper/gradle-wrapper.jar present" \
  || { echo "  MISS  wrapper    gradle/wrapper/gradle-wrapper.jar — run 'gradle wrapper --gradle-version 8.11.1'"; missing=$((missing+1)); }

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -n "$sdk" ] && [ -d "$sdk/platforms" ]; then
  printf '  ok    sdk        %s (%s)\n' "$sdk" "$(ls "$sdk/platforms" | tr '\n' ' ')"
else
  printf '  MISS  sdk        — set ANDROID_HOME to an SDK with platform 36\n'; missing=$((missing+1))
fi
if [ -n "$sdk" ] && ls "$sdk/ndk"/*/source.properties >/dev/null 2>&1; then
  echo "  ok    ndk        $(ls "$sdk/ndk" | tr '\n' ' ')"
else
  echo "  MISS  ndk        — install NDK 27.x (arm64-v8a toolchain)"; missing=$((missing+1))
fi
command -v cmake >/dev/null 2>&1 && echo "  ok    cmake      $(cmake --version | head -1)" \
  || { echo "  MISS  cmake      — SDK CMake 3.22.1 or system cmake"; missing=$((missing+1)); }

echo
if [ "$missing" -eq 0 ]; then
  echo "RESULT: READY — 'gradle :app:assembleDebug' should work."
  exit 0
fi
echo "RESULT: NOT READY — $missing component(s) missing. Build, tests and APK are impossible here."
[ "$report_only" -eq 1 ] && exit 0
exit 1
