#!/usr/bin/env bash
# Rebrands a forked Sanuu7/AndroidHarness@afc5fce into "Mochi Harness"
# so it installs cleanly side-by-side next to the original AndroidHarness app.
#
# - Changes applicationId: com.androidharness.app -> com.mochiharness.app
# - Keeps namespace = "com.androidharness.app" so Kotlin imports & upstream merges stay clean
# - Changes deep-link scheme: androidharness://mcp -> mochiharness://mcp (AndroidManifest.xml:142)
# - Shizuku, WorkspaceDocumentsProvider, and FileProvider already use ${applicationId}.*
# - Renames app_name -> Mochi Harness (values/strings.xml:4)
# - Generates a separate local signing keystore if requested (never commit *.jks!)
set -euo pipefail

APP_NAME="Mochi Harness"
NEW_APP_ID="com.mochiharness.app"
NEW_SCHEME="mochiharness"

sed -i.bak 's|applicationId = "com\.androidharness\.app"|applicationId = "'"$NEW_APP_ID"'"|' app/build.gradle.kts
sed -i.bak 's|<string name="app_name" translatable="false">AndroidHarness</string>|<string name="app_name" translatable="false">'"$APP_NAME"'</string>|' app/src/main/res/values/strings.xml
sed -i.bak 's|android:scheme="androidharness"|android:scheme="'"$NEW_SCHEME"'"|' app/src/main/AndroidManifest.xml

rm -f app/build.gradle.kts.bak app/src/main/res/values/strings.xml.bak app/src/main/AndroidManifest.xml.bak

echo 'Verified manifest authorities (all inherit ${applicationId}):'
grep -n "android:authorities=" app/src/main/AndroidManifest.xml || true

echo ""
echo "Updated identifiers:"
grep -nE "applicationId =|namespace =" app/build.gradle.kts | head -n 5
grep -n "app_name" app/src/main/res/values/strings.xml | head -n 2
grep -n 'android:scheme="mochiharness"' app/src/main/AndroidManifest.xml | head -n 2

echo ""
echo "Optional: generate a unique signing keystore (do NOT commit *.jks to GitHub):"
echo "  keytool -genkeypair -v -keystore mochi-harness-release.jks -alias mochi -keyalg RSA -keysize 4096 -validity 10000"
echo "Done. Build side-by-side debug APK with: ./gradlew assembleDebug"
