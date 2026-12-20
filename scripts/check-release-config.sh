#!/usr/bin/env bash
# Regression checks for release build configuration. Run from any directory.
set -u
cd "$(dirname "$0")/../android" || exit 1

fail=0
expect_failure() { # <description> <expected message fragment> <gradle args...>
  local desc=$1 fragment=$2
  shift 2
  local out
  if out=$(./gradlew --console=plain --no-configuration-cache "$@" 2>&1); then
    echo "FAIL: $desc: build succeeded but should have failed"
    fail=1
  elif grep -q -- "$fragment" <<<"$out"; then
    echo "ok: $desc"
  else
    echo "FAIL: $desc: failed without the expected message '$fragment'"
    fail=1
  fi
}

expect_success() { # <description> <gradle args...>
  local desc=$1
  shift
  if out=$(./gradlew --console=plain --no-configuration-cache "$@" 2>&1); then
    echo "ok: $desc"
  else
    echo "FAIL: $desc: build failed but should have succeeded"
    echo "$out" | tail -20
    fail=1
  fi
}

# Signing variables must not leak in from the caller's environment.
unset HERMES_RELEASE_STORE_FILE HERMES_RELEASE_STORE_PASSWORD HERMES_RELEASE_KEY_ALIAS \
  HERMES_RELEASE_KEY_PASSWORD HERMES_ALLOW_DEBUG_SIGNING

expect_failure "assembleRelease without signing config or opt-in" \
  "Release signing properties are not set" :app:assembleRelease
expect_failure "packageRelease without signing config or opt-in" \
  "Release signing properties are not set" :mobile:packageRelease
expect_failure "abbreviated task name assR without signing config or opt-in" \
  "Release signing properties are not set" :app:assR
expect_failure "bundleRelease without signing config or opt-in" \
  "Release signing properties are not set" :mobile:bundleRelease
expect_success "debug tests and release lint do not need signing" \
  --dry-run :app:testDebugUnitTest :app:lintRelease :mobile:lintRelease
expect_success "assembleRelease with the debug signing opt-in" \
  --dry-run -PallowDebugSigning=true assembleRelease
expect_failure "missing VERSION_CODE" "Gradle property VERSION_CODE" \
  -PVERSION_CODE= :app:tasks
expect_failure "non-numeric VERSION_CODE" "must be a positive integer" \
  -PVERSION_CODE=abc :mobile:tasks
expect_failure "empty VERSION_NAME" "Gradle property VERSION_NAME" \
  -PVERSION_NAME= :app:tasks

exit $fail
