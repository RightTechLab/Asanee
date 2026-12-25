#!/usr/bin/env bash
# Runs the shared module's Compose UI tests on an iOS simulator.
# Usage: ui-test.sh [screenshot dir]   (the tests save one PNG for every state of the design there)
# Run `ffi.sh build` first after a change in Rust: the tests link the library it leaves behind.
# The Kotlin Toolchain does not bundle compose resources into the iOS test binary (observed: fonts
# fail with MissingResourceException), so this stages them where the binary looks, links, and runs.
set -euo pipefail
APP=$(cd "$(dirname "$0")/../app" && pwd)
OUT=${1:-}
RES=$APP/build/tasks/_shared_linkIosSimulatorArm64TestDebug/compose-resources/composeResources/com.asanee.app.resources
cd "$APP"
stage() { mkdir -p "$RES" && cp -R "$APP/shared/composeResources/." "$RES/"; }
if [ -n "$OUT" ]; then export SIMCTL_CHILD_ASANEE_SHOTS="$OUT"; fi
# Linking can clear the staged files, so it comes first.
./kotlin task :shared:linkIosSimulatorArm64TestDebug
stage
./kotlin test -m shared -p iosSimulatorArm64
