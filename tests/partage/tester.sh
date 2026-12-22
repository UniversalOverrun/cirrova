#!/usr/bin/env bash
# Deux PC simulés (Linux, root) partagent un cloud S3 local : chacun doit voir l'autre, son historique et ses verrous,
# quel que soit le réglage du bucket. Usage : tester.sh CHEMIN_DE_RCLONE
set -euo pipefail
ici=$(cd "$(dirname "$0")" && pwd)
export RCLONE_ESSAI=$(realpath "$1") DOTNET_CLI_TELEMETRY_OPTOUT=1
t=$(mktemp -d); s3=
export RCLONE_CONFIG_CNX_TYPE=s3 RCLONE_CONFIG_CNX_PROVIDER=Other RCLONE_CONFIG_CNX_ENDPOINT=http://127.0.0.1:5588 \
  RCLONE_CONFIG_CNX_ACCESS_KEY_ID=essai RCLONE_CONFIG_CNX_SECRET_ACCESS_KEY=essai
trap 'fermer; kill $s3 2>/dev/null || true; rm -rf "$t"' EXIT
dotnet build "$ici/Partage.csproj" -c Release -o "$t/pc" -v q -nologo
echecs=0
fermer() { kill -9 $(cat "$t"/*.lecteur 2>/dev/null) 2>/dev/null || true; rm -f "$t"/*.lecteur; }
# utiliser PC DISTANT PORT [options] -- FICHIER… : le cache de rclone, sans WinFsp (même code que « mount »). Les fichiers
# écrits restent à envoyer.
utiliser() { local nom=$1 distant=$2 port=$3; shift 3; local options=()
  while [ "$1" != -- ]; do options+=("$1"); shift; done; shift
  "$RCLONE_ESSAI" serve webdav "$distant" --addr "127.0.0.1:$port" --vfs-cache-mode full --vfs-write-back 1h --use-server-modtime \
    --cache-dir "$t/$nom/config/Cirrova/cache/lecteur1" "${options[@]}" >"$t/$nom.log" 2>&1 & echo $! >"$t/$nom.lecteur"; disown
  curl -s --retry 20 --retry-connrefused --retry-delay 1 -o /dev/null "http://127.0.0.1:$port/"
  local f; for f in "$@"; do
    curl -sf -X MKCOL "http://127.0.0.1:$port/$(dirname "$f" | sed 's/é/%C3%A9/g')/" >/dev/null || true
    printf '%s' "${contenu:-$f}" | curl -sf -T - "http://127.0.0.1:$port/$(sed 's/é/%C3%A9/g' <<<"$f")" >/dev/null || { echo "ÉCHEC   écriture de $f"; exit 1; }
  done; }
cloud() { fermer; [ -z "$s3" ] || { kill "$s3"; wait "$s3" 2>/dev/null || true; }; rm -rf "$t"/PC-* "$t/s3"; mkdir -p "$t"/s3/{archives,docs,vide}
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
utiliser PC-A cnx:docs 5591 -- 'Projet/été.txt'
utiliser PC-B cnx: 5592 -- docs/Autre/note.txt archives/secret.txt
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
utiliser PC-B cnx:docs 5592 -- commun.txt; utiliser PC-A cnx:docs 5591 -- commun.txt
pc PC-B publier docs commun.txt
pc PC-B premier docs >"$t/b.txt" & attente=$!
sleep 4; pc PC-A publier docs commun.txt; a=$(pc PC-A lire docs); wait $attente; b=$(cat "$t/b.txt")
contient "$a" "BLOQUE commun.txt"; contient "$b" "VERROU PC-A docs/commun.txt"; absent "$b" BLOQUE

echo "== Réglage du bucket changé : l'historique reste partagé"
cloud
SANS_REGLAGE=1 pc PC-A publier docs avant.txt; pc PC-B publier docs; sleep 1.1
pc PC-A publier "$tous"; b=$(pc PC-B lire docs); contient "$b" "HISTORIQUE PC-A Ajouté avant.txt"
pc PC-A publier docs simple.txt; sleep 1.1; pc PC-A publier "$tous" archives/multi.txt
b=$(pc PC-B lire "$tous")
contient "$b" "HISTORIQUE PC-A Ajouté docs/simple.txt"; contient "$b" "HISTORIQUE PC-A Ajouté archives/multi.txt"

echo "== Place ouverte dans Roblox Studio"
cloud
utiliser PC-A cnx:docs 5591 -- Jeu/place.rbxl Jeu/place.rbxl.lock Jeu/yarn.lock
find "$t/PC-A" -path '*vfsMeta*' -name place.rbxl -delete   # enregistrée il y a longtemps : seul le .lock l'indique
pc PC-A publier docs; b=$(pc PC-B lire docs)
contient "$b" "VERROU PC-A docs/Jeu/place.rbxl"; absent "$b" "rbxl.lock"; contient "$b" "VERROU PC-A docs/Jeu/yarn.lock"

echo "== Deux PC sur tous les buckets, sans activité"
cloud
pc PC-A publier "$tous"; pc PC-B publier "$tous"
a=$(pc PC-A lire "$tous")
contient "$a" "PC PC-B 9.9.9"; absent "$a" ERREUR

echo "== Mêmes buckets choisis dans un ordre différent"
cloud
utiliser PC-A cnx: 5591 -- docs/a.txt; utiliser PC-B cnx: 5592 -- archives/b.txt
pc PC-A publier 'docs, archives' docs/a.txt; pc PC-B publier 'archives, docs' archives/b.txt
a=$(pc PC-A lire 'docs, archives'); b=$(pc PC-B lire 'archives, docs')
contient "$a" "PC PC-B 9.9.9"; contient "$a" "VERROU PC-B archives/b.txt"; contient "$a" "HISTORIQUE PC-B Ajouté archives/b.txt"
contient "$b" "PC PC-A 9.9.9"; contient "$b" "VERROU PC-A docs/a.txt"

echo "== Fichiers oubliés dans d'anciens dossiers du cache"
cloud
echo propre > "$t/s3/docs/lu.txt"; pareil=déjà-envoyé
contenu=ancien utiliser PC-A cnx:docs 5591 -- double.txt conflit.txt 'Projet/été.txt'
contenu=$pareil; for f in pareil.txt; do printf '%s' "$contenu" | curl -sf -T - http://127.0.0.1:5591/$f >/dev/null; done; unset contenu
curl -sf http://127.0.0.1:5591/lu.txt >/dev/null; fermer; sleep 1.1
contenu=récent utiliser PC-A cnx:docs 5593 --s3-directory-markers -- double.txt; fermer; sleep 1.1
printf 'version du cloud' | "$RCLONE_ESSAI" -q rcat cnx:docs/conflit.txt; printf '%s' "$pareil" | "$RCLONE_ESSAI" -q rcat cnx:docs/pareil.txt
[ "$(ls "$t/PC-A/config/Cirrova/cache/lecteur1/vfsMeta" | wc -l)" = 2 ] || { echo "ÉCHEC   deux anciens dossiers attendus"; echecs=$((echecs+1)); }
a=$(RCLONE_CORRIGE=$RCLONE_ESSAI pc PC-A recuperer docs)
a="$a
$(cd "$t/s3/docs" && grep -r . . | sed -E 's/récupéré [^)]*/récupéré/' | sort)"
contient "$a" "ENVOYE docs/Projet/été.txt"; contient "$a" "./Projet/été.txt:ancien"
contient "$a" "./double.txt:récent"; contient "$a" "./double (récupéré).txt:ancien"
contient "$a" "./conflit.txt:version du cloud"; contient "$a" "./conflit (récupéré).txt:ancien"
absent "$a" "ENVOYE docs/pareil"; absent "$a" ECHEC
[ -z "$(ls -A "$t/PC-A/config/Cirrova/cache/lecteur1/vfsMeta" "$t/PC-A/config/Cirrova/cache/lecteur1/vfs" | grep cnx)" ] \
  && echo "ok      anciens dossiers vidés" || { echo "ÉCHEC   anciens dossiers restants"; find "$t/PC-A/config/Cirrova/cache"; echecs=$((echecs+1)); }

echo "== Cloud injoignable : l'erreur est dite"
kill "$s3"; wait "$s3" 2>/dev/null || true; s3=
a=$(pc PC-A lire "$tous")
contient "$(grep -o '^ERREUR pc' <<<"$a")" "ERREUR pc"

[ "$echecs" = 0 ] && echo "Tout est bon." || { echo "$echecs échec(s)."; exit 1; }
