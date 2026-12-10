#!/usr/bin/env bash
# Maven Central rate-limits shared CI runner IPs (HTTP 429, KI-16). `settings.gradle.kts` therefore lists
# Google's official Central mirror *before* repo1. This script checks that the mirror actually answers
# from where we are running and, if it does not, removes those lines so the build falls back to repo1
# exactly as it did before — an unreachable repository is a hard failure in Gradle, which would be worse
# than the throttling we are working around.
set -uo pipefail

MIRROR="https://maven-central.storage-download.googleapis.com/maven2"
PROBE="$MIRROR/org/codehaus/groovy/groovy/3.0.21/groovy-3.0.21.pom"

if curl -fsS --max-time 25 -o /dev/null "$PROBE"; then
  echo "Maven Central mirror reachable — keeping it ahead of repo1"
  exit 0
fi

echo "::warning title=Maven mirror unreachable::falling back to repo1 (earlier 429s may return)"
sed -i '/maven-central\.storage-download\.googleapis\.com/d' settings.gradle.kts
grep -n "repo1.maven.org" settings.gradle.kts || true
