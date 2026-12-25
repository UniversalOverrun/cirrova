#!/usr/bin/env bash
# Fabrique l'APK de Cirrova pour Android, sans Gradle : aapt2, javac, d8 et apksigner du SDK Android.
# Usage : construire.sh SORTIE.apk
#   ANDROID_HOME       dossier du SDK (build-tools et plateforme 34 ou plus)
#   CLE, MDP           fichier de clé (.jks, alias « cirrova ») et son mot de passe
#   MOTEUR             dossier du moteur déjà fabriqué (moteur/construire.sh) ; sinon il est fabriqué pour les téléphones (arm64)
#   VERSION, CODE      remplacent la version écrite dans AndroidManifest.xml (essais)
#   ESSAI=http://…     copie d'essai : faux GitHub à cette adresse, tests inclus. Jamais publiée.
set -euo pipefail
ici=$(cd "$(dirname "$0")" && pwd)
sortie=$(realpath -m "$1")
outils=$(ls -d "$ANDROID_HOME"/build-tools/* | grep -E '/[0-9.]+$' | sort -V | tail -1)
plateforme=$ANDROID_HOME/platforms/android-34/android.jar
[ -f "$plateforme" ] || plateforme=$(ls "$ANDROID_HOME"/platforms/android-*/android.jar | grep -E 'android-[0-9]+/' | sort -V | tail -1)
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
cp -r "$ici/AndroidManifest.xml" "$ici/res" "$ici/src" "$t/"
if [ -n "${ESSAI:-}" ]; then
  cp -r "$ici/tests/essai/src/." "$t/src/"
  sed -i "s#>https://api.github.com/repos/[^<]*#>$ESSAI/api#; s#>https://github.com/[^<]*#>$ESSAI/page#" "$t/res/values/strings.xml"
  sed -i 's#</application>#<activity android:name=".Visionneuse" android:label="Visionneuse A" android:exported="true"><intent-filter><action android:name="android.intent.action.VIEW" /><category android:name="android.intent.category.DEFAULT" /><data android:scheme="content" android:mimeType="text/plain" /></intent-filter></activity><activity-alias android:name=".VisionneuseB" android:targetActivity=".Visionneuse" android:label="Visionneuse B" android:exported="true"><intent-filter><action android:name="android.intent.action.VIEW" /><category android:name="android.intent.category.DEFAULT" /><data android:scheme="content" android:mimeType="text/plain" /></intent-filter></activity-alias><activity-alias android:name=".VisionneuseC" android:targetActivity=".Visionneuse" android:label="Visionneuse C" android:exported="true"><intent-filter><action android:name="android.intent.action.VIEW" /><category android:name="android.intent.category.DEFAULT" /><data android:scheme="content" android:mimeType="essai/autre" /></intent-filter></activity-alias></application>#' "$t/AndroidManifest.xml"
  sed -i 's#<application#<instrumentation android:name=".Essai" android:targetPackage="app.cirrova" />\n    <application#' "$t/AndroidManifest.xml"
fi
version=(); [ -z "${VERSION:-}" ] || version=(--version-name "$VERSION" --version-code "$CODE" --replace-version)
mkdir -p "$t/gen" "$t/classes" "$(dirname "$sortie")"
"$outils/aapt2" compile --dir "$t/res" -o "$t/res.zip"
"$outils/aapt2" link -o "$t/base.apk" -I "$plateforme" --manifest "$t/AndroidManifest.xml" --java "$t/gen" "${version[@]}" "$t/res.zip"
find "$t/src" "$t/gen" -name '*.java' > "$t/sources"
javac -nowarn -Xlint:-options -encoding UTF-8 -source 8 -target 8 -bootclasspath "$plateforme:$outils/core-lambda-stubs.jar" -d "$t/classes" "@$t/sources"
(cd "$t/classes" && jar cf "$t/classes.jar" .)
"$outils/d8" --release --min-api 29 --lib "$plateforme" --output "$t" "$t/classes.jar"
[ -n "${MOTEUR:-}" ] || { MOTEUR=$t/moteur; "$ici/moteur/construire.sh" "$MOTEUR" arm64-v8a; }
cp -r "$MOTEUR" "$t/lib"; mkdir "$t/assets"; cp "$ici/moteur/LICENCES.txt" "$t/assets/"
(cd "$t" && zip -q -X -r base.apk classes.dex lib assets)
"$outils/zipalign" -f -p 4 "$t/base.apk" "$t/aligne.apk"
export MDP
"$outils/apksigner" sign --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
  --ks "$CLE" --ks-pass env:MDP --ks-key-alias cirrova --out "$sortie" "$t/aligne.apk"
"$outils/apksigner" verify "$sortie"
rm -f "$sortie.idsig"
ls -l "$sortie"
