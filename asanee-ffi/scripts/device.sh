#!/usr/bin/env bash
# Builds the iOS app and installs it on a connected iPhone or iPad as a separate app,
# "Asanee Next" (com.krittakrub.asanee.dev), so it sits beside the old Asanee (com.krittakrub.asanee) and never replaces
# it or its data. The project files are changed only for the build and put back afterwards.
# Usage: device.sh [--debug] [device UDID]   (default: the first connected physical device)
# Either way the app is signed for development, so a trusted computer can attach a debugger to it while the phone is
# unlocked. Only TestFlight or App Store signing takes that away (get-task-allow).
set -euo pipefail
FFI=$(cd "$(dirname "$0")/.." && pwd)
APP=$FFI/app
PBX=$APP/iosApp/module.xcodeproj/project.pbxproj
PLIST=$APP/iosApp/src/Info.plist
DEV_ID=com.krittakrub.asanee.dev

VARIANT=Release
if [ "${1:-}" = --debug ]; then VARIANT=Debug; shift; fi
DEVICE=${1:-$(xcrun devicectl list devices 2>/dev/null | awk '/physical/ && $0 !~ /unavailable/ { for (i = 1; i <= NF; i++) if ($i ~ /^[0-9A-F]{8}-[0-9A-F]{16}$/) { print $i; exit } }')}
[ -n "$DEVICE" ] || { echo "device.sh: no connected device. Plug in the phone, unlock it, trust this Mac, and turn on Developer Mode." >&2; exit 1; }

TEAM=${ASANEE_TEAM:-$(cat "$FFI/.team" 2>/dev/null || true)}
[[ $TEAM =~ ^[A-Z0-9]{10}$ ]] || { echo "device.sh: put your Apple Team ID in $FFI/.team, or in ASANEE_TEAM." >&2; exit 1; }

"$FFI/scripts/ffi.sh" build >/dev/null
# Not beside the originals: Xcode puts whatever lies in src into the app.
KEPT=$(mktemp -d); cp "$PBX" "$KEPT/pbxproj"; cp "$PLIST" "$KEPT/plist"
restore() { cp "$KEPT/pbxproj" "$PBX"; cp "$KEPT/plist" "$PLIST"; rm -rf "$KEPT"; }
trap restore EXIT
sed -i '' "s/PRODUCT_BUNDLE_IDENTIFIER = \"com.krittakrub.asanee\";/PRODUCT_BUNDLE_IDENTIFIER = \"$DEV_ID\";/" "$PBX"
sed -i '' "s/CODE_SIGN_STYLE = Automatic;/CODE_SIGN_STYLE = Automatic; DEVELOPMENT_TEAM = $TEAM;/" "$PBX"
/usr/libexec/PlistBuddy -c "Delete :CFBundleDisplayName" "$PLIST" 2>/dev/null || true
/usr/libexec/PlistBuddy -c "Add :CFBundleDisplayName string 'Asanee Next'" "$PLIST"

(cd "$APP" && ./kotlin build -m iosApp -p iosArm64 -v "$(tr '[:upper:]' '[:lower:]' <<<"$VARIANT")")
BUILT=$APP/build/tasks/_iosApp_buildIosAppIosArm64$VARIANT/bin/$VARIANT-iphoneos/app.app
[ "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$BUILT/Info.plist")" = "$DEV_ID" ] || { echo "device.sh: built app is not $DEV_ID; refusing to install over the old Asanee" >&2; exit 1; }

xcrun devicectl device install app --device "$DEVICE" "$BUILT"
xcrun devicectl device process launch --device "$DEVICE" "$DEV_ID" || echo "device.sh: installed; open Asanee Next on the phone (a first install may need the developer to be trusted in Settings › General › VPN & Device Management)."
