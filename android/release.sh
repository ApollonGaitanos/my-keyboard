#!/bin/sh
# Χτίζει, ελέγχει και βγάζει νέα έκδοση στο GitHub: τα κινητά τη βρίσκουν μόνα τους. Θέλει ό,τι και το build.sh, και gh.
set -e
cd "$(dirname "$0")/.."
OUT=android/build/release
KEY=56fa546706c53dda99a0bb65e4314718c1b87608032aadbfba4ac08485f845cc
[ -z "$(git status --porcelain)" ] || { echo "Υπάρχουν αλλαγές χωρίς commit"; exit 1; }
git fetch -q origin main
[ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main)" ] || { echo "Το commit δεν έχει ανέβει στο main"; exit 1; }
android/build.sh assembleRelease testReleaseUnitTest
rm -rf "$OUT" && mkdir -p "$OUT"
cp android/app/build/outputs/apk/release/app-release.apk "$OUT/keyboard.apk"
B=$(ls -d "$ANDROID_HOME"/build-tools/* | tail -1)
"$B/apksigner" verify --print-certs "$OUT/keyboard.apk" 2>/dev/null | grep -q "$KEY" || { echo "Λάθος κλειδί υπογραφής"; exit 1; }
INFO=$("$B/aapt2" dump badging "$OUT/keyboard.apk" | head -1)
CODE=$(echo "$INFO" | sed "s/.*versionCode='\([0-9]*\)'.*/\1/")
NAME=$(echo "$INFO" | sed "s/.*versionName='\([^']*\)'.*/\1/")
SHA=$( (sha256sum "$OUT/keyboard.apk" 2>/dev/null || shasum -a 256 "$OUT/keyboard.apk") | cut -d' ' -f1)
echo "{\"code\": $CODE, \"name\": \"$NAME\", \"sha256\": \"$SHA\", \"file\": \"keyboard.apk\"}" > "$OUT/version.json"
gh release create "v$NAME" "$OUT/keyboard.apk" "$OUT/version.json" --target "$(git rev-parse HEAD)" --title "$NAME" --notes "${1:-}"
