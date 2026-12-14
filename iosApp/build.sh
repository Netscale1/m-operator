#!/bin/sh
# Builds the iOS app for the booted simulator (or the device id given as $1).
set -e
cd "$(dirname "$0")"
DEST=${1:+id=$1}
xcodebuild -project iosApp.xcodeproj -scheme iosApp -configuration Debug -sdk iphonesimulator \
  -destination "${DEST:-platform=iOS Simulator,name=iPhone 17 Pro}" -derivedDataPath build CODE_SIGNING_ALLOWED=NO build \
  | grep -E "error:|BUILD SUCCEEDED|BUILD FAILED" || true
