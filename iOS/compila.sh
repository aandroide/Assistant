#!/bin/bash
# Compila S4Me Assistant per iOS. Serve un Mac con Xcode.
# uso: iOS/compila.sh iphoneos         -> build/S4MeAssistant.ipa, non firmato: lo firma chi lo installa
#      iOS/compila.sh iphonesimulator  -> build/iphonesimulator/S4MeAssistant.app, per le prove
set -euo pipefail
cd "$(dirname "$0")"
SDK="${1:-iphoneos}"
APP="build/$SDK/S4MeAssistant.app"
if [ "$SDK" = "iphoneos" ]; then
  TARGET="arm64-apple-ios15.0"; PIATTAFORMA="iPhoneOS"
else
  TARGET="$(uname -m)-apple-ios15.0-simulator"; PIATTAFORMA="iPhoneSimulator"
fi
rm -rf "build/$SDK"
mkdir -p "$APP"
xcrun --sdk "$SDK" swiftc -swift-version 5 -O -parse-as-library -module-name S4MeAssistant \
  -target "$TARGET" Sorgenti/*.swift -o "$APP/S4MeAssistant"
cp Risorse/*.png "$APP/"
cp Risorse/Info.plist "$APP/Info.plist"
P="$APP/Info.plist"
V="$(xcrun --sdk "$SDK" --show-sdk-version)"
plutil -insert CFBundleSupportedPlatforms -json "[\"$PIATTAFORMA\"]" "$P"
plutil -insert DTPlatformName -string "$SDK" "$P"
plutil -insert DTPlatformVersion -string "$V" "$P"
plutil -insert DTSDKName -string "$SDK$V" "$P"
plutil -convert binary1 "$P"
printf 'APPL????' > "$APP/PkgInfo"
if [ "$SDK" = "iphoneos" ]; then
  rm -rf build/Payload build/S4MeAssistant.ipa
  mkdir build/Payload
  cp -R "$APP" build/Payload/
  (cd build && zip -qry S4MeAssistant.ipa Payload && rm -rf Payload)
  ls -l build/S4MeAssistant.ipa
else
  codesign --force --sign - "$APP"
fi
