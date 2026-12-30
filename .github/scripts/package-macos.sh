#!/usr/bin/env bash
set -euo pipefail

app="desktopApp/build/compose/binaries/main/app/360 Viewer.app"
stage=$(mktemp -d "$RUNNER_TEMP/volume.XXXXXX")
image="dist/360-Viewer-v$VERSION-$PLATFORM.dmg"

case "$PLATFORM/$(uname -m)" in
  macos-arm64/arm64) native=macos-arm64 ;;
  macos-x64/x86_64) native=macos ;;
  *) echo "Unexpected architecture for $PLATFORM" >&2; exit 1 ;;
esac
test -x "$app/Contents/MacOS/360 Viewer"
test -f "$app/Contents/runtime/Contents/Home/lib/server/libjvm.dylib"
test "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' "$app/Contents/Info.plist")" = "$VERSION"
lipo "$app/Contents/MacOS/360 Viewer" -verify_arch "$(uname -m)"
lipo "$app/Contents/runtime/Contents/Home/lib/server/libjvm.dylib" -verify_arch "$(uname -m)"
for module in lwjgl lwjgl-glfw lwjgl-bgfx; do
  test -s "$app/Contents/app/resources/lwjgl/$module-"[0-9]*"-natives-$native.jar"
done
if ! codesign -d "$app" 2>/dev/null; then
  codesign --sign - --deep --timestamp=none "$app"
fi
codesign --verify --deep --strict "$app"

mkdir -p dist
ditto "$app" "$stage/360 Viewer.app"
ln -s /Applications "$stage/Applications"
hdiutil create -quiet -volname "360 Viewer" -srcfolder "$stage" -format UDZO "$image"
hdiutil verify "$image"
