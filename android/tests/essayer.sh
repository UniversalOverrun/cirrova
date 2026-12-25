#!/usr/bin/env bash
# Essais sur un téléphone Android (émulateur) : deux appareils partagent un cloud S3 local, le téléphone et un PC qui
# fait tourner le vrai code de Cirrova pour Windows (tests/partage). Puis mise à jour depuis un faux GitHub.
# Usage : essayer.sh RCLONE        Il faut : adb, dotnet, go, sudo, ANDROID_HOME et le NDK.
set -euo pipefail
ici=$(cd "$(dirname "$0")" && pwd); android=$(dirname "$ici")
rclone=$(realpath "$1"); t=$(mktemp -d); echecs=0; s3=; pids=()
export DOTNET_CLI_TELEMETRY_OPTOUT=1 RCLONE_CONFIG_CNX_TYPE=s3 RCLONE_CONFIG_CNX_PROVIDER=Other RCLONE_CONFIG_CNX_ENDPOINT=http://127.0.0.1:5588 \
  RCLONE_CONFIG_CNX_ACCESS_KEY_ID=essai RCLONE_CONFIG_CNX_SECRET_ACCESS_KEY=essai
trap 'kill $s3 "${pids[@]}" 2>/dev/null || true; sudo rm -rf "$t"' EXIT
sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')

contient() { if grep -qxF -- "$2" <<<"$1"; then echo "ok      $2"; else echo "ÉCHEC   attendu : $2"; echo "$1"; echecs=$((echecs+1)); fi; }
debut() { if grep -qF -- "$2" <<<"$1"; then echo "ok      $2…"; else echo "ÉCHEC   attendu : $2…"; echo "$1"; echecs=$((echecs+1)); fi; }
absent() { if grep -q -- "$2" <<<"$1"; then echo "ÉCHEC   inattendu : $2"; echo "$1"; echecs=$((echecs+1)); else echo "ok      pas de « $2 »"; fi; }
# Un autre appareil écrit dans le cloud (par S3 : rclone ne voit pas tout de suite un fichier posé dans son dossier).
cloud() { echo "$2" | "$rclone" rcat "cnx:$1"; }
fichier() { local r; r=$(cat "$t/s3/$1" 2>/dev/null || echo ABSENT); if [ "$r" = "$2" ]; then echo "ok      $1 = $2"; else echo "ÉCHEC   $1 : « $r » au lieu de « $2 »"; echecs=$((echecs+1)); fi; }
# tel CAS [nom valeur]… : un essai de tests/essai (Essai.java)
tel() { local a="-e cas $1" r; shift; while [ $# -gt 0 ]; do a="$a -e $1 '$2'"; shift 2; done
  r=$(adb shell "am instrument -w $a app.cirrova/.Essai" | tr -d '\r')
  if grep -qE 'ÉCHEC|INSTRUMENTATION_FAILED|crashed' <<<"$r"; then echo "$r" >&2; echo x >>"$t/echecs"; fi; echo "$r"; }
pc() { sudo env "PATH=$PATH" "DOTNET_ROOT=${DOTNET_ROOT:-}" "RCLONE_ESSAI=$rclone" $(env | grep ^RCLONE_CONFIG) ${CONNEXION:+"CONNEXION=$CONNEXION"} XDG_CONFIG_HOME="$t/pc/config" TMPDIR="$t/pc/tmp" \
  unshare --uts sh -c 'hostname PC-A; exec dotnet "$@"' _ "$t/bin/Partage.dll" "$@"; }
# Le PC a des fichiers modifiés, pas encore envoyés : un vrai cache rclone.
pc_utilise() { mkdir -p "$t/pc"/{config,tmp}
  "$rclone" serve webdav cnx: --addr 127.0.0.1:5591 --vfs-cache-mode full --vfs-write-back 1h --use-server-modtime --cache-dir "$t/pc/config/Cirrova/cache/lecteur1" >"$t/pc.log" 2>&1 & local p=$!
  curl -s --retry 20 --retry-connrefused --retry-delay 1 -o /dev/null http://127.0.0.1:5591/
  for f in "$@"; do curl -s -X MKCOL -o /dev/null "http://127.0.0.1:5591/$(dirname "$f")/"; printf 'PC' | curl -sf -T - "http://127.0.0.1:5591/$f"; done; kill -9 $p; }

echo "== Fabrication"
keytool -genkeypair -keystore "$t/a.jks" -alias cirrova -keyalg RSA -keysize 2048 -validity 100 -dname CN=Essai -storepass essai1 2>/dev/null
keytool -genkeypair -keystore "$t/b.jks" -alias cirrova -keyalg RSA -keysize 2048 -validity 100 -dname CN=Autre -storepass essai1 2>/dev/null
"$android/moteur/construire.sh" "$t/moteur" x86_64
export MDP=essai1 MOTEUR=$t/moteur ESSAI=http://127.0.0.1:8099
site=$t/site/page/releases/download; mkdir -p "$site"/android-v9.9.{1,2} "$t/site/api"
CLE=$t/a.jks "$android/construire.sh" "$t/appli.apk" & un=$!
CLE=$t/a.jks VERSION=9.9.1 CODE=991 "$android/construire.sh" "$site/android-v9.9.1/Cirrova-Android-9.9.1.apk" & deux=$!
CLE=$t/b.jks VERSION=9.9.2 CODE=992 "$android/construire.sh" "$site/android-v9.9.2/Cirrova-Android-9.9.2.apk" & trois=$!
dotnet build "$ici/../../tests/partage/Partage.csproj" -c Release -o "$t/bin" -v q -nologo
wait $un; wait $deux; wait $trois

mkdir -p "$t"/s3/{archives,docs,vide}; echo original >"$t/s3/docs/note.txt"
"$rclone" serve s3 --addr 127.0.0.1:5588 "$t/s3" >"$t/s3.log" 2>&1 & s3=$!
python3 -m http.server 8099 --bind 127.0.0.1 --directory "$t/site" >"$t/site.log" 2>&1 & pids+=($!)
adb reverse tcp:5588 tcp:5588; adb reverse tcp:8099 tcp:8099
adb uninstall app.cirrova >/dev/null 2>&1 || true
adb install "$t/appli.apk"
[ "$sdk" -lt 33 ] || adb shell pm grant app.cirrova android.permission.POST_NOTIFICATIONS

echo "== Règles"
tel lecteur bucket docs >/dev/null
echo "$(tel unitaires)" | grep -E 'ok|ÉCHEC'

echo "== Historique de la 0.2.0 converti, puis lecteur passé sur tous les buckets"
mkdir -p "$t/s3/docs/.cirrova/journal/TELEPHONE"; echo '{}' >"$t/s3/docs/.cirrova/journal/TELEPHONE/android-2026-01-01.log"
tel ancien objet Avant/ancien.txt >/dev/null; tel publier >/dev/null
[ ! -e "$t/s3/docs/.cirrova/journal/TELEPHONE/android-2026-01-01.log" ] && echo "ok      ancien journal remplacé" || { echo "ÉCHEC   ancien journal"; echecs=$((echecs+1)); }
contient "$(tel lecteur bucket '(tous les buckets)')" "LECTEUR (tous les buckets) essai"

echo "== Téléphone sur tous les buckets, PC sur un seul"
tel dossier parent docs/ nom Projet >/dev/null
r=$(tel ecrire fichiers 'docs/Projet/été.txt|archives/secret.txt' nouveau oui); contient "$r" "FAIT docs/Projet/été.txt"
fichier docs/Projet/été.txt docs/Projet/été.txt
mkdir -p "$t/s3/docs/PC"; pc_utilise docs/PC/note.txt; pc publier docs PC/note.txt
a=$(pc lire docs); b=$(tel lire)
debut "$a" "PC TELEPHONE "; contient "$a" "VERROU TELEPHONE docs/Projet/été.txt"; contient "$a" "BLOQUE Projet/été.txt"
contient "$a" "HISTORIQUE TELEPHONE Ajouté Projet/été.txt"; contient "$a" "HISTORIQUE TELEPHONE Dossier créé Projet"
contient "$a" "HISTORIQUE TELEPHONE Ajouté Avant/ancien.txt"; absent "$a" secret; absent "$a" ERREUR
contient "$b" "PC PC-A 9.9.9"; contient "$b" "VERROU PC-A docs/PC/note.txt"; contient "$b" "BLOQUE docs/PC/note.txt"
contient "$b" "HISTORIQUE PC-A Ajouté docs/PC/note.txt"; contient "$b" "HISTORIQUE TELEPHONE Ajouté docs/Avant/ancien.txt"; absent "$b" ERREUR
[ ! -e "$t/s3/vide/.cirrova" ] && echo "ok      bucket inutilisé laissé intact" || { echo "ÉCHEC   .cirrova dans un bucket inutilisé"; echecs=$((echecs+1)); }

echo "== Le téléphone se signale de lui-même : appli ouverte, puis remplacée par une mise à jour"
fiche_seule() { for i in $(seq "$1"); do "$rclone" lsf cnx:docs/.cirrova/pc 2>/dev/null | grep -qx TELEPHONE.json && { echo "ok      $2"; return; }; sleep 1; done; echo "ÉCHEC   $2"; adb logcat -d | grep -i cirrova | tail -20; echecs=$((echecs+1)); }
adb shell am force-stop app.cirrova; "$rclone" deletefile cnx:docs/.cirrova/pc/TELEPHONE.json
adb shell am start -W -n app.cirrova/.MainActivity >/dev/null; fiche_seule 20 "signalé à l'ouverture, sans transfert"
# Pas de « force-stop » ici : Android ne prévient plus une appli arrêtée de force, même de sa propre mise à jour. L'installation l'arrête.
adb shell input keyevent HOME; sleep 2; "$rclone" deletefile cnx:docs/.cirrova/pc/TELEPHONE.json
adb install -r "$t/appli.apk" >/dev/null; fiche_seule 60 "signalé après une mise à jour, sans ouvrir l'appli"

echo "== Fichier utilisé sur le PC : lecture seule sur le téléphone"
cloud docs/PC/note.txt cloud
contient "$(tel ouvrir fichiers docs/PC/note.txt)" "LU cloud"
debut "$(tel ecrire fichiers docs/PC/note.txt)" "REFUSE docs/PC/note.txt : « note.txt » est utilisé sur PC-A"
debut "$(tel supprimer fichiers docs/PC/note.txt)" "REFUSE docs/PC/note.txt : « note.txt » est utilisé sur PC-A"
debut "$(tel supprimer fichiers docs/PC/)" "REFUSE docs/PC/ : « note.txt » est utilisé sur PC-A"
debut "$(tel renommer de docs/PC/note.txt vers autre.txt)" "REFUSE docs/PC/note.txt : « note.txt » est utilisé sur PC-A"
fichier docs/PC/note.txt cloud

echo "== Plusieurs fichiers et dossiers à la fois"
for f in Lot/a Lot/b Lot/c Lot/Sous/d Cible/x PC/libre; do cloud "docs/$f.txt" "$f"; done
lot="touche $(tel nom | sed -n 's/^NOM //p')|touche docs|touche Lot"
gestes() { tel gestes gestes "$1" | grep -E 'ok|ÉCHEC|écran'; }
gestes "$lot|long a.txt|voir 1 sélectionné|touche b.txt|touche Sous|voir 3 sélectionnés|touche b.txt|voir 2 sélectionnés|touche b.txt|touche Copier|voir Choisis où copier 3 éléments|retour|touche Cible|touche Ici|voir Sous|voir a.txt|voir b.txt"
fichier docs/Cible/a.txt Lot/a; fichier docs/Cible/b.txt Lot/b; fichier docs/Cible/Sous/d.txt Lot/Sous/d; fichier docs/Cible/c.txt ABSENT; fichier docs/Lot/a.txt Lot/a
gestes "$lot|long a.txt|touche c.txt|touche Déplacer|voir Choisis où déplacer 2 éléments|retour|touche Cible|touche Ici|voir 1 sur 2 déplacé|voir « a.txt » : « a.txt » existe déjà|touche OK|voir c.txt"
fichier docs/Cible/c.txt Lot/c; fichier docs/Lot/c.txt ABSENT; fichier docs/Lot/a.txt Lot/a
gestes "$lot|long b.txt|touche Plus…|voir Ouvrir avec…|voir Enregistrer sur le téléphone…|retour|voir 1 sélectionné|retour|absent 1 sélectionné|touche Actions pour b.txt|voir Enregistrer sur le téléphone…|retour|voir a.txt"
gestes "$lot|long b.txt|touche Tout|touche Supprimer|voir Supprimer 3 éléments|touche Supprimer|voir Dossier vide"
fichier docs/Lot/a.txt ABSENT; fichier docs/Lot/b.txt ABSENT; fichier docs/Lot/Sous/d.txt ABSENT; fichier docs/Cible/b.txt Lot/b
gestes "${lot%Lot}PC|long libre.txt|touche note.txt|touche Supprimer|voir Supprimer 2 éléments|touche Supprimer|voir 1 sur 2 supprimé|voir « note.txt » : « note.txt » est utilisé sur PC-A|touche OK|absent libre.txt"
fichier docs/PC/libre.txt ABSENT; fichier docs/PC/note.txt cloud
a=$(pc lire docs); contient "$a" "HISTORIQUE TELEPHONE Supprimé Lot/b.txt"; contient "$a" "HISTORIQUE TELEPHONE Ajouté Cible/b.txt"

echo "== Ouvrir avec : la liste, le choix retenu, l'oubli"
cloud docs/Cible/lu.txt bonjour
cible="${lot%Lot}Cible"; avec="$cible|touche Actions pour lu.txt|touche Ouvrir avec…"
gestes "$avec|voir Visionneuse A|voir Visionneuse B|absent Visionneuse C|touche Visionneuse B|voir VisionneuseB : bonjour"
gestes "$cible|touche lu.txt|voir Visionneuse A|touche Toujours utiliser cette appli pour les fichiers .txt|touche Visionneuse B|voir VisionneuseB : bonjour"
gestes "$cible|touche lu.txt|voir VisionneuseB : bonjour"
gestes "$avec|voir Utilisée pour les fichiers .txt|touche Visionneuse A|voir Visionneuse : bonjour"
gestes "$cible|touche lu.txt|voir VisionneuseB : bonjour"
gestes "$avec|touche Toutes les applis|defile Visionneuse C|touche Toujours utiliser cette appli pour les fichiers .txt|touche Visionneuse C|voir VisionneuseC : bonjour"
gestes "$cible|touche lu.txt|voir VisionneuseC : bonjour"
gestes "$avec|touche Oublier le choix|touche lu.txt|voir Visionneuse A|voir Visionneuse B"

echo "== Le cloud a changé entre-temps : rien n'est écrasé"
contient "$(tel ouvrir fichiers docs/note.txt)" "LU original"
cloud docs/note.txt 'version du PC'
contient "$(tel ecrire fichiers docs/note.txt contenu telephone)" "FAIT docs/note.txt"
fichier docs/note.txt 'version du PC'
fichier "$(cd "$t/s3" && ls docs/note\ \(récupéré*.txt 2>/dev/null | head -1)" telephone
tel ouvrir fichiers docs/note.txt >/dev/null; contient "$(tel ecrire fichiers docs/note.txt contenu suite)" "FAIT docs/note.txt"; fichier docs/note.txt suite

echo "== Dossiers renommés et supprimés"
contient "$(tel renommer de docs/Projet/ vers Fini)" "FAIT docs/Projet/"; fichier docs/Fini/été.txt docs/Projet/été.txt
contient "$(tel supprimer fichiers docs/Fini/)" "FAIT docs/Fini/"; fichier docs/Fini/été.txt ABSENT
a=$(pc lire docs); contient "$a" "HISTORIQUE TELEPHONE Dossier renommé Projet"; contient "$a" "HISTORIQUE TELEPHONE Dossier supprimé Fini"
contient "$a" "HISTORIQUE TELEPHONE Supprimé Fini/été.txt"

echo "== Actions sans envoi de fichier : l'historique part tout seul"
seul() { contient "$1" "HISTORIQUE TELEPHONE Dossier créé $2"; contient "$1" "HISTORIQUE TELEPHONE Supprimé $2.txt"
  contient "$1" "HISTORIQUE TELEPHONE Dossier créé $2-vide"; contient "$1" "HISTORIQUE TELEPHONE Dossier supprimé $2-vide"; }
cloud docs/Ouverte.txt x; cloud docs/Fermee.txt x
contient "$(tel seul nom Ouverte fichiers docs/Ouverte.txt attente 12)" "FAIT docs/Ouverte.txt"
seul "$(pc lire docs)" Ouverte
# Appli arrêtée aussitôt : Android la relance pour envoyer l'historique.
contient "$(tel seul nom Fermee fichiers docs/Fermee.txt attente 0)" "FAIT docs/Fermee.txt"
for i in $(seq 18); do a=$(pc lire docs); grep -q 'Dossier supprimé Fermee-vide' <<<"$a" && break; sleep 5; done
seul "$a" Fermee

echo "== Écrans"
adb logcat -c; echo "$(tel ecrans)" | grep -E 'ok|ÉCHEC'
plantage=$(adb logcat -d -b crash); if [ -n "$(grep app.cirrova <<<"$plantage")" ]; then echo "ÉCHEC   plantage"; echo "$plantage"; echecs=$((echecs+1)); fi

echo "== Un serveur SFTP remplace le cloud S3 : même appli, même PC"
mkdir -p "$t/nas/Mes docs"
serveur_sftp() { "$rclone" serve sftp "$t/nas" --addr 127.0.0.1:5589 --user essai --pass essai --dir-cache-time 1s >>"$t/sftp.log" 2>&1 & sftp=$!; pids+=($sftp); }
serveur_sftp; adb reverse tcp:5589 tcp:5589
nas() { local r; r=$(cat "$t/nas/Mes docs/$1" 2>/dev/null || echo ABSENT); if [ "$r" = "$2" ]; then echo "ok      $1 = $2"; else echo "ÉCHEC   $1 : « $r » au lieu de « $2 »"; echecs=$((echecs+1)); fi; }
tel moteur | grep -E 'ok|ÉCHEC'
r=$(tel compte); grep -E 'ok|ÉCHEC|CHAMPS' <<<"$r"; contient "$r" "LECTEUR NAS SFTP · 127.0.0.1/Mes docs"
contient "$(tel ecrire fichiers 'Fichiers/été.txt|Fichiers/note.txt' nouveau oui)" "FAIT Fichiers/été.txt"
nas été.txt Fichiers/été.txt
contient "$(tel ecrire fichiers Fichiers/note.txt contenu telephone-tele-1)" "FAIT Fichiers/note.txt"; nas note.txt telephone-tele-1
tel ouvrir fichiers Fichiers/note.txt >/dev/null; sleep 2; echo 'version du NAS' >"$t/nas/Mes docs/note.txt"; sleep 2
contient "$(tel ecrire fichiers Fichiers/note.txt contenu telephone)" "FAIT Fichiers/note.txt"
nas note.txt 'version du NAS'; nas "$(cd "$t/nas/Mes docs" && ls note\ \(récupéré*.txt 2>/dev/null | head -1)" telephone
tel dossier parent Fichiers/ nom Projet >/dev/null; tel ecrire fichiers 'Fichiers/Projet/a.txt|Fichiers/Projet/b.txt' nouveau oui >/dev/null
contient "$(tel renommer de Fichiers/Projet/ vers Fini)" "FAIT Fichiers/Projet/"; nas Fini/a.txt Fichiers/Projet/a.txt; nas Projet/a.txt ABSENT
gestes "touche NAS|touche Fini|long a.txt|touche b.txt|touche Copier|voir Choisis où copier 2 éléments|retour|touche Ici|voir a.txt|voir Fini"
nas a.txt Fichiers/Projet/a.txt; nas Fini/b.txt Fichiers/Projet/b.txt
contient "$(tel supprimer fichiers Fichiers/Fini/)" "FAIT Fichiers/Fini/"; [ ! -e "$t/nas/Mes docs/Fini" ] && echo "ok      dossier supprimé" || { echo "ÉCHEC   dossier encore là"; echecs=$((echecs+1)); }
# Un PC avec le même serveur : historique, verrous et fiches, dans les deux sens.
export CONNEXION='{"Fournisseur":"Sftp","Hote":"127.0.0.1","Port":5589,"Utilisateur":"essai","Racine":"Mes docs"}'
sudo rm -rf "$t/pc"; mkdir -p "$t/pc"/{config,tmp}
contient "$(pc compte Fichiers essai)" CONNECTE
tel ecrire fichiers Fichiers/été.txt contenu été >/dev/null
a=$(pc lire Fichiers); debut "$a" "PC TELEPHONE "; contient "$a" "VERROU TELEPHONE Fichiers/été.txt"; contient "$a" "BLOQUE été.txt"
contient "$a" "HISTORIQUE TELEPHONE Ajouté été.txt"; contient "$a" "HISTORIQUE TELEPHONE Dossier renommé Projet"; absent "$a" ERREUR
pc publier Fichiers du-pc.txt; b=$(tel lire); contient "$b" "PC PC-A 9.9.9"; contient "$b" "HISTORIQUE PC-A Ajouté du-pc.txt"; absent "$b" ERREUR
unset CONNEXION
# Serveur éteint, puis rallumé : l'envoi attend et repart.
kill $sftp; wait $sftp 2>/dev/null || true
r=$(adb shell "am instrument -w -e cas coupure -e fichiers Fichiers/coupure.txt app.cirrova/.Essai" | tr -d '\r'); contient "$r" "EN ATTENTE Fichiers/coupure.txt : Serveur injoignable (adresse, port ou connexion Internet)."
serveur_sftp; sleep 2; tel relancer >/dev/null; nas coupure.txt Fichiers/coupure.txt

echo "== Mises à jour"
annonce() { python3 - "$t/site" "$@" <<'P'
import hashlib, json, pathlib, sys
site, *versions = sys.argv[1:]; r = [{"tag_name": "v99.0.0", "draft": False, "prerelease": False, "assets": []}]
for v in versions:
    f = pathlib.Path(site, f"page/releases/download/android-v{v}/Cirrova-Android-{v}.apk"); b = f.read_bytes()
    r.append({"tag_name": f"android-v{v}", "draft": False, "prerelease": False, "assets": [{"name": f.name, "size": len(b), "digest": "sha256:" + hashlib.sha256(b).hexdigest()}]})
pathlib.Path(site, "api/releases").write_text(json.dumps(r))
P
}
version() { adb shell dumpsys package app.cirrova | tr -d '\r' | sed -n 's/^ *versionName=//p' | head -1; }
avant=$(version)
adb shell appops set app.cirrova REQUEST_INSTALL_PACKAGES allow
annonce; debut "$(tel maj)" "ETAT Tu as la dernière version ($avant)"
annonce 9.9.1; contient "$(tel maj actives non)" "TOUJOURS LA"; [ "$(version)" = "$avant" ] && echo "ok      désactivées : rien n'est installé" || { echo "ÉCHEC   installée malgré tout"; echecs=$((echecs+1)); }
annonce 9.9.2; r=$(tel maj 2>/dev/null || true); debut "$r" "pas signée avec le même certificat"; : >"$t/echecs"
annonce 9.9.1; r=$(adb shell "am instrument -w -e cas maj app.cirrova/.Essai" || true)
for i in $(seq 30); do [ "$(version)" = 9.9.1 ] && break; sleep 1; done
if [ "$sdk" -ge 31 ]; then
  [ "$(version)" = 9.9.1 ] && echo "ok      mise à jour installée toute seule" || { echo "ÉCHEC   version $(version)"; echo "$r"; adb logcat -d | grep -iE 'cirrova|PackageInstaller' | tail -40; echecs=$((echecs+1)); }
else
  adb shell dumpsys notification | grep -q 'pkg=app.cirrova' && echo "ok      mise à jour proposée dans une notification" || { echo "ÉCHEC   pas de notification"; echo "$r"; echecs=$((echecs+1)); }
  adb install -r "$site/android-v9.9.1/Cirrova-Android-9.9.1.apk"
fi
contient "$(tel ouvrir fichiers Fichiers/note.txt)" "LU version du NAS"   # lecteur et clés toujours là

[ -s "$t/echecs" ] && echecs=$((echecs+$(wc -l <"$t/echecs")))
[ "$echecs" = 0 ] && echo "Tout est bon." || { echo "$echecs échec(s)."; exit 1; }
