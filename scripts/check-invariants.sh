#!/usr/bin/env bash
# Architectural invariants that are cheaper to check statically than in review.
# Runs without a JDK/Gradle/Android SDK, so it works in this environment and in CI.
# Exit code 0 = all invariants hold. Any violation prints "FAIL" and fails the run.
set -uo pipefail
cd "$(dirname "$0")/.."

fails=0
pass() { printf '  ok    %s\n' "$1"; }
fail() { printf '  FAIL  %s\n' "$1"; fails=$((fails + 1)); }

echo "== module wiring =="
while read -r mod; do
  [ -z "$mod" ] && continue
  dir="${mod#:}"
  [ "$dir" = "app" ] || [ -d "$dir" ] || { fail "settings declares $mod but $dir/ does not exist"; continue; }
  [ -f "$dir/build.gradle.kts" ] && pass "$mod has a build script" || fail "$mod has no build.gradle.kts"
done < <(grep -oE 'include\(":[a-z-]+"\)|":[a-z-]+' settings.gradle.kts | tr -d '"' | sed 's/include(//' | sort -u)

echo "== SDK levels (ADR-0017) =="
if grep -rq 'minSdk = 3[3-9]\|minSdk = [4-9][0-9]' --include=build.gradle.kts .; then
  fail "a module raises minSdk above 31 — the target device is API 31"
else pass "no module requires minSdk > 31"; fi
if grep -rq 'minSdk = 2[0-9]' --include=build.gradle.kts .; then
  fail "a module lowers minSdk below 31 — unsupported configuration"
else pass "no module lowers minSdk below 31"; fi
grep -q 'minSdk = 31' app/build.gradle.kts && pass "app minSdk = 31" || fail "app minSdk is not 31"
sdks=$(grep -rhoE 'compileSdk = [0-9]+' --include=build.gradle.kts . | sort -u | tr '\n' ' ')
[ "$sdks" = "compileSdk = 35 " ] && pass "single compileSdk across modules (35)" || fail "compileSdk differs between modules: $sdks"

echo "== network posture (ADR-0013) =="
if grep -q 'android.permission.INTERNET' app/src/main/AndroidManifest.xml; then
  if [ -f app/src/main/kotlin/app/karin/app/net/NetworkPolicy.kt ]; then
    pass "INTERNET permission is present and guarded by NetworkPolicy"
  else
    fail "INTERNET is requested without app/.../net/NetworkPolicy.kt (ADR-0013 violation)"
  fi
else pass "no INTERNET permission in the manifest"; fi
grep -q 'usesCleartextTraffic="true"' app/src/main/AndroidManifest.xml && fail "cleartext traffic enabled" || pass "cleartext traffic not enabled"
# Match real usage, not the word: the UI legitimately *says* "no WebView" on the status screen.
if grep -rqE 'android\.webkit|WebViewClient|\.loadUrl\(|WebView\(' --include='*.kt' --include='*.xml' .; then
  fail "WebView usage found (forbidden by ADR-0013)"
else pass "no WebView usage"; fi

echo "== telemetry / cloud SDKs =="
if grep -rqiE 'firebase|crashlytics|sentry|amplitude|mixpanel|appcenter|datadog' --include='*.toml' --include='*.kts' .; then
  fail "a telemetry/cloud SDK appears in the build files"
else pass "no telemetry SDK in build files"; fi

echo "== backup exclusions (threat model T-09) =="
grep -q 'allowBackup="false"' app/src/main/AndroidManifest.xml && pass "allowBackup=false" || fail "allowBackup is not false"
grep -q 'device-transfer' app/src/main/res/xml/data_extraction_rules.xml && pass "D2D transfer exclusions present" || fail "data extraction rules missing"

echo "== logging hygiene =="
if grep -rnE 'Log\.[vd]\(|println\(' --include='*.kt' core-*/ memory/ agent/ sync-telegram/ 2>/dev/null | grep -v 'src/test'; then
  fail "logging in non-app modules (media content must never reach logcat)"
else pass "no logging calls in library modules"; fi

echo "== secrets =="
if grep -rqiE '(api[_-]?key|token|secret)\s*=\s*"[A-Za-z0-9_\-]{16,}"' --include='*.kt' --include='*.kts' .; then
  fail "a hardcoded credential-looking literal was found"
else pass "no hardcoded credentials"; fi

echo "== test presence =="
modules_with_tests=0
for m in core-common core-domain core-data-search core-data-vector core-pipeline memory agent engine-llm sync-telegram; do
  if compgen -G "$m/src/test/kotlin/**/*.kt" > /dev/null 2>&1 || compgen -G "$m/src/test/java/**/*.kt" > /dev/null 2>&1 \
     || [ -n "$(find "$m/src/test" -name '*.kt' 2>/dev/null)" ]; then
    modules_with_tests=$((modules_with_tests + 1)); pass "$m has tests"
  else fail "$m has no tests"; fi
done

echo "== dependency coordinates resolve-checked =="
if grep -q 'VERIFY' gradle/libs.versions.toml; then
  fail "libs.versions.toml still contains unverified coordinates"
else pass "no unverified coordinates in the version catalogue"; fi

echo "== native source pinning =="
if [ -d native/llama ]; then
  if [ -f native/llama.commit ] && [ "$(git -C native/llama rev-parse HEAD 2>/dev/null)" = "$(cat native/llama.commit)" ]; then
    pass "native/llama is at the pinned commit"
  else fail "native/llama does not match native/llama.commit"; fi
else
  pass "native/llama absent (stub CMake path is used) — recorded as KI-01"
fi

echo
if [ "$fails" -eq 0 ]; then
  echo "RESULT: PASS ($modules_with_tests/10 tested modules present)"
  exit 0
fi
echo "RESULT: FAIL ($fails violation(s))"
exit 1
