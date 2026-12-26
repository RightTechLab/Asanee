#!/usr/bin/env bash
# Archives "Asanee" (com.krittakrub.asanee) for TestFlight. It sits beside the "Asanee Next" of device.sh and shares no
# data with it. On a phone that has the old Expo app from the same team it replaces that app.
# Usage: testflight.sh [--upload]
#   Without --upload it stops at the archive and sends nothing to Apple.
#   With it, Xcode's signed-in account makes what is missing (app id, certificate, profile) and uploads the build. The app
#   must already exist in App Store Connect.
set -euo pipefail
FFI=$(cd "$(dirname "$0")/.." && pwd)
APP=$FFI/app
APP_ID=com.krittakrub.asanee
ARCHIVE=$FFI/../target/asanee.xcarchive

UPLOAD=0
case ${1:-} in
  --upload) UPLOAD=1 ;;
  '') ;;
  *) echo "Usage: testflight.sh [--upload]" >&2; exit 2 ;;
esac
TEAM=${ASANEE_TEAM:-$(cat "$FFI/.team" 2>/dev/null || true)}
[[ $TEAM =~ ^[A-Z0-9]{10}$ ]] || { echo "testflight.sh: put your Apple Team ID in $FFI/.team, or in ASANEE_TEAM." >&2; exit 1; }

"$FFI/scripts/ffi.sh" build >/dev/null
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT

rm -rf "$ARCHIVE"
# TestFlight refuses a build number it has seen, so the time is the number.
xcodebuild archive -quiet -project "$APP/iosApp/module.xcodeproj" -scheme app -configuration Release -destination 'generic/platform=iOS' \
  -archivePath "$ARCHIVE" PRODUCT_BUNDLE_IDENTIFIER="$APP_ID" DEVELOPMENT_TEAM="$TEAM" CURRENT_PROJECT_VERSION="$(date +%Y%m%d%H%M)"
BUILT=$ARCHIVE/Products/Applications/app.app
[ "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$BUILT/Info.plist")" = "$APP_ID" ] || { echo "testflight.sh: the archive is not $APP_ID" >&2; exit 1; }
[ -f "$BUILT/PrivacyInfo.xcprivacy" ] || { echo "testflight.sh: the archive has no privacy manifest, which Apple requires" >&2; exit 1; }
echo "testflight.sh: archived $ARCHIVE"
[ "$UPLOAD" = 1 ] || exit 0

cat > "$TMP/options.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>method</key><string>app-store-connect</string>
<key>destination</key><string>upload</string>
<key>teamID</key><string>$TEAM</string>
</dict></plist>
PLIST
xcodebuild -exportArchive -archivePath "$ARCHIVE" -exportPath "$TMP/export" -exportOptionsPlist "$TMP/options.plist" -allowProvisioningUpdates
echo "testflight.sh: uploaded. App Store Connect shows the build after Apple has processed it."
