#!/usr/bin/env bash
# Deux PC simulés (Linux, root) partagent un cloud S3 local : chacun doit voir l'autre, son historique et ses verrous,
# quel que soit le réglage du bucket. Usage : tester.sh CHEMIN_DE_RCLONE
set -euo pipefail
ici=$(cd "$(dirname "$0")" && pwd)
export RCLONE_ESSAI=$(realpath "$1") DOTNET_CLI_TELEMETRY_OPTOUT=1
t=$(mktemp -d); s3=
trap 'kill $s3 2>/dev/null || true; rm -rf "$t"' EXIT
dotnet build "$ici/Partage.csproj" -c Release -o "$t/pc" -v q -nologo
echecs=0
cloud() { [ -z "$s3" ] || { kill "$s3"; wait "$s3" 2>/dev/null || true; }; rm -rf "$t"/PC-* "$t/s3"; mkdir -p "$t"/s3/{archives,docs,vide}
  "$RCLONE_ESSAI" serve s3 --addr 127.0.0.1:5588 "$t/s3" >"$t/s3.log" 2>&1 & s3=$!; sleep 2; }
pc() { local nom=$1; shift; mkdir -p "$t/$nom/config" "$t/$nom/tmp"
  XDG_CONFIG_HOME="$t/$nom/config" TMPDIR="$t/$nom/tmp" unshare --uts sh -c 'hostname "$1"; shift; exec dotnet "$@"' _ "$nom" "$t/pc/Partage.dll" "$@"; }
contient() { if grep -qxF -- "$2" <<<"$1"; then echo "ok      $2"; else echo "ÉCHEC   attendu : $2"; echo "$1"; echecs=$((echecs+1)); fi; }
absent() { if grep -q -- "$2" <<<"$1"; then echo "ÉCHEC   inattendu : $2"; echo "$1"; echecs=$((echecs+1)); else echo "ok      pas de « $2 »"; fi; }
tous='(tous les buckets)'

echo "== Un PC sur un seul bucket, l'autre sur tous"
cloud
mkdir -p "$t/s3/docs/.cirrova/journal/PC-A" "$t/PC-A/config/Cirrova/journal/lecteur1"
echo '{}' | tee "$t/s3/docs/.cirrova/journal/PC-A/2026-01-01_000000.log" > "$t/PC-A/config/Cirrova/journal/lecteur1/2026-01-01_000000.log"
echo '{}' > "$t/s3/docs/.cirrova/journal/PC-A/android-2026-01-01.log"
pc PC-A publier docs 'Projet/été.txt'
pc PC-B publier "$tous" docs/Autre/note.txt archives/secret.txt
a=$(pc PC-A lire docs); b=$(pc PC-B lire "$tous")
contient "$a" "PC PC-A 9.9.9"; contient "$a" "PC PC-B 9.9.9"
contient "$a" "VERROU PC-B docs/Autre/note.txt"
contient "$a" "BLOQUE Autre/note.txt"
contient "$a" "HISTORIQUE PC-B Ajouté Autre/note.txt"
contient "$a" "HISTORIQUE PC-B Lecteur monté"
absent "$a" secret; absent "$a" ERREUR
contient "$b" "PC PC-A 9.9.9"; contient "$b" "PC PC-B 9.9.9"
contient "$b" "VERROU PC-A docs/Projet/été.txt"
contient "$b" "BLOQUE docs/Projet/été.txt"
contient "$b" "HISTORIQUE PC-A Ajouté docs/Projet/été.txt"
absent "$b" ERREUR
[ ! -e "$t/s3/vide/.cirrova" ] && echo "ok      bucket inutilisé laissé intact" || { echo "ÉCHEC   .cirrova créé dans un bucket inutilisé"; echecs=$((echecs+1)); }
[ ! -e "$t/s3/docs/.cirrova/journal/PC-A/2026-01-01_000000.log" ] && [ -e "$t/s3/docs/.cirrova/journal/PC-A/android-2026-01-01.log" ] \
  && echo "ok      ancien journal remplacé, les autres gardés" || { echo "ÉCHEC   anciens journaux"; echecs=$((echecs+1)); }

echo "== Même fichier modifié sur les deux : le premier garde la main"
cloud
pc PC-B publier docs commun.txt
pc PC-B premier docs >"$t/b.txt" & attente=$!
sleep 4; pc PC-A publier docs commun.txt; a=$(pc PC-A lire docs); wait $attente; b=$(cat "$t/b.txt")
contient "$a" "BLOQUE commun.txt"; contient "$b" "VERROU PC-A docs/commun.txt"; absent "$b" BLOQUE

echo "== Deux PC sur tous les buckets, sans activité"
cloud
pc PC-A publier "$tous"; pc PC-B publier "$tous"
a=$(pc PC-A lire "$tous")
contient "$a" "PC PC-B 9.9.9"; absent "$a" ERREUR

echo "== Mêmes buckets choisis dans un ordre différent"
cloud
pc PC-A publier 'docs, archives' docs/a.txt; pc PC-B publier 'archives, docs' archives/b.txt
a=$(pc PC-A lire 'docs, archives'); b=$(pc PC-B lire 'archives, docs')
contient "$a" "PC PC-B 9.9.9"; contient "$a" "VERROU PC-B archives/b.txt"; contient "$a" "HISTORIQUE PC-B Ajouté archives/b.txt"
contient "$b" "PC PC-A 9.9.9"; contient "$b" "VERROU PC-A docs/a.txt"

echo "== Cloud injoignable : l'erreur est dite"
kill "$s3"; wait "$s3" 2>/dev/null || true; s3=
a=$(pc PC-A lire "$tous")
contient "$(grep -o '^ERREUR pc' <<<"$a")" "ERREUR pc"

[ "$echecs" = 0 ] && echo "Tout est bon." || { echo "$echecs échec(s)."; exit 1; }
