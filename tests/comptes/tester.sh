#!/usr/bin/env bash
# Services autres que S3, avec le vrai code de Cirrova et de vrais serveurs locaux : SFTP, FTP, FTPS, WebDAV, SMB (samba) et
# Azure (azurite). Deux PC simulés créent chacun leur compte, puis se voient avec l'historique et les verrous.
# Google Drive, Dropbox, OneDrive et Box : seule la connexion par le navigateur est jouée, face à un faux service.
# Usage (Linux, root) : tester.sh CHEMIN_DE_RCLONE        Il faut : dotnet, samba, openssl, ssh-keygen, python3 (pyftpdlib, pyopenssl), et azurite dans le PATH.
set -euo pipefail
ici=$(cd "$(dirname "$0")" && pwd)
export RCLONE_ESSAI=$(realpath "$1") DOTNET_CLI_TELEMETRY_OPTOUT=1
t=$(mktemp -d); chmod 755 "$t"; echecs=0; pids=()
trap 'kill "${pids[@]}" 2>/dev/null || true; [ -z "${GARDER:-}" ] || cp -r "$t" "$GARDER"; rm -rf "$t"; echo "${reserves:-}" >/proc/sys/net/ipv4/ip_local_reserved_ports || true' EXIT
# rclone attend le retour du navigateur sur ce port fixe. Linux peut le donner au hasard à une connexion sortante des essais
# précédents, et la connexion échoue (« address already in use ») : il est réservé.
reserves=$(cat /proc/sys/net/ipv4/ip_local_reserved_ports)
echo "${reserves:+$reserves,}53682" >/proc/sys/net/ipv4/ip_local_reserved_ports || echo "Port 53682 non réservé : l'essai du navigateur peut échouer."
dotnet build "$ici/../partage/Partage.csproj" -c Release -o "$t/pc" -v q -nologo
contient() { if grep -qxF -- "$2" <<<"$1"; then echo "ok      $2"; else echo "ÉCHEC   attendu : $2"; echo "$1"; echecs=$((echecs+1)); fi; }
absent() { if grep -q -- "$2" <<<"$1"; then echo "ÉCHEC   inattendu : $2"; echo "$1"; echecs=$((echecs+1)); else echo "ok      pas de « $2 »"; fi; }
pc() { local nom=$1; shift; mkdir -p "$t/$nom/config" "$t/$nom/tmp"
  XDG_CONFIG_HOME="$t/$nom/config" TMPDIR="$t/$nom/tmp" unshare --uts sh -c 'hostname "$1"; shift; exec dotnet "$@"' _ "$nom" "$t/pc/Partage.dll" "$@"; }
# Le rclone d'un PC, avec son compte, comme le lance Cirrova. Toujours dans un sous-shell (« exec »).
rc() { local nom=$1; shift
  exec env RCLONE_CONFIG="$t/$nom/config/Cirrova/comptes/lecteur1.conf" RCLONE_CONFIG_PASS=essai ${racine+RCLONE_CONFIG_CNX_TYPE=combine "RCLONE_CONFIG_CNX_UPSTREAMS=\"Fichiers=base:$racine\""} "$RCLONE_ESSAI" "$@"; }
serveur() { "$RCLONE_ESSAI" serve "$1" "$t/disque" --addr "127.0.0.1:$2" --user essai --pass 'p@ss é"1' "${@:3}" >"$t/$1-$2.log" 2>&1 & pids+=($!); }
attendre() { for i in $(seq 60); do (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null && return; sleep 0.25; done; echo "ÉCHEC   rien n'écoute sur le port $1"; exit 1; }

# essai BUCKET : deux PC avec le compte $CONNEXION
essai() { local b=$1 a port
  rm -rf "$t"/PC-*
  for p in PC-A PC-B; do contient "$(pc $p compte "$b" "$secret" "${phrase:-}")" CONNECTE; done
  local f="$t/PC-A/config/Cirrova/comptes/lecteur1.conf"
  head -3 "$f" | grep -q RCLONE_ENCRYPT_V0 && ! grep -q -e essai -e host "$f" && echo "ok      compte chiffré" || { echo "ÉCHEC   compte en clair"; echecs=$((echecs+1)); }
  contient "$(pc PC-A compte "$b")" CONNECTE                       # réglages modifiés, mot de passe laissé vide
  if [ "$mauvais" = oui ]; then contient "$(pc PC-C compte "$b" faux)" "ECHEC identifiant ou mot de passe refusé."; fi
  # PC-A écrit par le cache de rclone, comme dans son lecteur
  rc PC-A serve webdav "cnx:$b" --addr 127.0.0.1:5591 --vfs-cache-mode full --vfs-write-back 0s --use-server-modtime \
    --cache-dir "$t/PC-A/config/Cirrova/cache/lecteur1" >"$t/lecteur.log" 2>&1 & local l=$!; pids+=($l)
  attendre 5591
  curl -sf -X MKCOL http://127.0.0.1:5591/Projet%20%C3%A9t%C3%A9/ >/dev/null
  echo bonjour | curl -sf -T - http://127.0.0.1:5591/Projet%20%C3%A9t%C3%A9/note.txt >/dev/null
  for i in $(seq 40); do [ "$(rc PC-B cat "cnx:$b/Projet été/note.txt" 2>/dev/null)" = bonjour ] && break; sleep 0.25; done
  contient "$(rc PC-B cat "cnx:$b/Projet été/note.txt" 2>&1)" bonjour
  curl -sf -X MOVE -H 'Destination: http://127.0.0.1:5591/Projet%20%C3%A9t%C3%A9/fini.txt' http://127.0.0.1:5591/Projet%20%C3%A9t%C3%A9/note.txt >/dev/null
  contient "$(rc PC-B lsf "cnx:$b/Projet été")" fini.txt
  [ "$(ls "$t/PC-A/config/Cirrova/cache/lecteur1/vfsMeta")" = cnx ] || [ "$corrige" = non ] && echo "ok      dossier du cache" || { echo "ÉCHEC   dossier du cache"; echecs=$((echecs+1)); }
  # Un fichier vient d'être modifié : verrou, historique et fiche passent par le service
  echo encore | curl -sf -T - http://127.0.0.1:5591/en-cours.txt >/dev/null; kill -9 $l; wait $l 2>/dev/null || true
  sed -i 's/"Dirty": *false/"Dirty": true/' $(find "$t/PC-A" -path '*vfsMeta*' -name en-cours.txt)
  a=$(pc PC-A publier "$b" en-cours.txt); absent "$a" ERREUR
  a=$(pc PC-B lire "$b")
  contient "$a" "PC PC-A 9.9.9"; contient "$a" "VERROU PC-A $b/en-cours.txt"; contient "$a" "BLOQUE en-cours.txt"
  contient "$a" "HISTORIQUE PC-A Ajouté en-cours.txt"; absent "$a" ERREUR
}
mkdir -p "$t/disque/Mes docs" "$t/disque/public/Sous dossier"
corrige=non; "$RCLONE_ESSAI" version | grep -q cirrova && corrige=oui
secret='p@ss é"1'; mauvais=oui; racine='Mes docs'
openssl req -x509 -newkey rsa:2048 -nodes -keyout "$t/cle.pem" -out "$t/cert.pem" -days 2 -subj /CN=localhost -addext subjectAltName=DNS:localhost,IP:127.0.0.1 2>/dev/null
ssh-keygen -q -t ed25519 -N 'phrase 1' -f "$t/ssh"; cp "$t/ssh.pub" "$t/autorisees"

echo "== SFTP"
serveur sftp 5701; attendre 5701
export CONNEXION='{"Fournisseur":"Sftp","Hote":"127.0.0.1","Port":5701,"Utilisateur":"essai","Racine":"Mes docs"}'; essai Fichiers
echo "== SFTP : un autre serveur prend la même adresse"
export CONNEXION="${CONNEXION/5701/5702}"; rm -rf "$t"/PC-A; usurpe=
lancer() { [ -z "$usurpe" ] || { kill $usurpe; wait $usurpe 2>/dev/null || true; }; rm -f "$t"/ssh2*; ssh-keygen -q -t ed25519 -N '' -f "$t/ssh2"
  "$RCLONE_ESSAI" serve sftp "$t/disque" --addr 127.0.0.1:5702 --user essai --pass "$secret" --key "$t/ssh2" >"$t/usurpe.log" 2>&1 & usurpe=$!; pids+=($usurpe); attendre 5702; }
lancer; contient "$(pc PC-A compte Fichiers "$secret")" CONNECTE
lancer
case "$(pc PC-A compte Fichiers)" in "ECHEC le serveur ne présente plus la même identité"*) echo "ok      serveur inconnu refusé";; *) echo "ÉCHEC   serveur inconnu accepté"; echecs=$((echecs+1));; esac
contient "$(pc PC-A compte Fichiers "$secret")" CONNECTE   # mot de passe saisi de nouveau : accepté
echo "== SFTP avec une clé protégée par une phrase"
"$RCLONE_ESSAI" serve sftp "$t/disque" --addr 127.0.0.1:5703 --user essai --authorized-keys "$t/autorisees" >"$t/sftp-cle.log" 2>&1 & pids+=($!); attendre 5703
export CONNEXION="{\"Fournisseur\":\"Sftp\",\"Hote\":\"127.0.0.1\",\"Port\":5703,\"Utilisateur\":\"essai\",\"Racine\":\"/Mes docs\",\"FichierCle\":\"$t/ssh\"}"
rm -rf "$t"/PC-A; contient "$(pc PC-A compte Fichiers '' 'phrase 1')" CONNECTE; contient "$(pc PC-A compte Fichiers)" CONNECTE

echo "== FTP"
serveur ftp 5711 --passive-port 5720-5760; attendre 5711; rm -rf "$t/disque/Mes docs"/{*,.cirrova}
export CONNEXION='{"Fournisseur":"Ftp","Hote":"127.0.0.1","Port":5711,"Utilisateur":"essai","Racine":"Mes docs","SecuriteFtp":"aucune"}'; essai Fichiers

echo "== FTPS, certificat vérifié"
python3 "$ici/serveur-ftps.py" "$t/disque" 5712 "$t/cert.pem" "$t/cle.pem" "$secret" 2>"$t/ftps.log" & pids+=($!); attendre 5712; rm -rf "$t/disque/Mes docs"/{*,.cirrova}
export CONNEXION='{"Fournisseur":"Ftp","Hote":"localhost","Port":5712,"Utilisateur":"essai","Racine":"Mes docs"}'; rm -rf "$t"/PC-A
contient "$(pc PC-A compte Fichiers "$secret")" "ECHEC le certificat du serveur n'est pas valide."
export RCLONE_CA_CERT="$t/cert.pem"; essai Fichiers; unset RCLONE_CA_CERT

echo "== WebDAV, dossier de départ vide"
rm -rf "$t/disque/Mes docs"/{*,.cirrova}; serveur webdav 5713; attendre 5713; racine=
export CONNEXION='{"Fournisseur":"WebDav","Hote":"http://127.0.0.1:5713","Utilisateur":"essai","TypeWebDav":"other"}'; essai Fichiers

echo "== SMB"
useradd -M essai-smb 2>/dev/null || true
mkdir -p "$t/smb"; cat >"$t/smb.conf" <<C
[global]
  server role = standalone server
  smb ports = 5714
  bind interfaces only = yes
  interfaces = 127.0.0.1
  private dir = $t/smb
  lock directory = $t/smb
  state directory = $t/smb
  cache directory = $t/smb
  pid directory = $t/smb
  ncalrpc dir = $t/smb/rpc
  log file = $t/smb/log
  load printers = no
[public]
  path = $t/disque/public
  read only = no
  force user = root
C
printf '%s\n%s\n' "$secret" "$secret" | smbpasswd -c "$t/smb.conf" -s -a essai-smb >/dev/null
setsid smbd -s "$t/smb.conf" --foreground --no-process-group </dev/null >"$t/smbd.log" 2>&1 & pids+=($!); attendre 5714; racine='public/Sous dossier'
export CONNEXION='{"Fournisseur":"Smb","Hote":"127.0.0.1","Port":5714,"Utilisateur":"essai-smb","Racine":"public/Sous dossier"}'; essai Fichiers
rm -rf "$t"/PC-A; export CONNEXION="${CONNEXION/public\//absent/}"; contient "$(pc PC-A compte Fichiers "$secret")" "ECHEC ce partage n'existe pas sur le serveur."

echo "== Azure"
unset racine; azurite --silent --skipApiVersionCheck --location "$t/azure" --blobPort 5715 --queuePort 5716 --tablePort 5717 >"$t/azure.log" 2>&1 & pids+=($!); attendre 5715
export RCLONE_AZUREBLOB_ENDPOINT=http://127.0.0.1:5715/devstoreaccount1
secret='Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw=='   # clé publique d'azurite
"$RCLONE_ESSAI" mkdir ":azureblob,account=devstoreaccount1,key='$secret':conteneur"
mauvais=non; export CONNEXION='{"Fournisseur":"Azure","Utilisateur":"devstoreaccount1"}'; essai conteneur
contient "$(rc PC-A lsf cnx:)" conteneur/

echo "== Connexion par le navigateur"
python3 "$ici/faux-service.py" 5718 & pids+=($!); attendre 5718
mkdir -p "$t/navigateur"; printf '#!/bin/sh\ncurl -sL "$1" >/dev/null 2>&1 &\n' >"$t/navigateur/xdg-open"; chmod +x "$t/navigateur/xdg-open"
for s in GoogleDrive:DRIVE Dropbox:DROPBOX Box:BOX; do
  rm -rf "$t"/PC-A; export CONNEXION="{\"Fournisseur\":\"${s%:*}\",\"Utilisateur\":\"identifiant\"}"
  r=$(export "RCLONE_${s#*:}_AUTH_URL=http://127.0.0.1:5718/oui" "RCLONE_${s#*:}_TOKEN_URL=http://127.0.0.1:5718/jeton" PATH="$t/navigateur:$PATH" HTTPS_PROXY=http://127.0.0.1:9 https_proxy=http://127.0.0.1:9; pc PC-A compte Fichiers secret)
  contient "$r" JETON
  RCLONE_CONFIG_PASS=essai "$RCLONE_ESSAI" config show --config "$t/PC-A/config/Cirrova/comptes/lecteur1.conf" base | grep -q '"refresh_token":"renouveler"' && echo "ok      ${s%:*} : jeton enregistré" || { echo "ÉCHEC   ${s%:*} : pas de jeton"; echo "$r"; echecs=$((echecs+1)); }
done
r=$(export RCLONE_BOX_AUTH_URL=http://127.0.0.1:5718/non RCLONE_BOX_TOKEN_URL=http://127.0.0.1:5718/jeton PATH="$t/navigateur:$PATH"; rm -rf "$t"/PC-A; pc PC-A compte Fichiers)
case "$r" in REFUS*) echo "ok      refus dans le navigateur signalé";; *) echo "ÉCHEC   refus ignoré : $r"; echecs=$((echecs+1));; esac

echo "== OneDrive et Google Drive : connexion, choix de l'espace et liste, face à un faux service"
openssl req -x509 -newkey rsa:2048 -nodes -keyout "$t/net.cle" -out "$t/net.pem" -days 2 -subj /CN=essai -addext subjectAltName=DNS:graph.microsoft.com,DNS:www.googleapis.com 2>/dev/null
python3 "$ici/faux-internet.py" 5719 "$t/net.pem" "$t/net.cle" >"$t/internet.log" & pids+=($!); attendre 5719
racine=
for s in OneDrive:ONEDRIVE:Coffre-fort/ GoogleDrive:DRIVE:Budget.url; do IFS=: read -r nom env attendu <<<"$s"
  rm -rf "$t"/PC-A; export CONNEXION="{\"Fournisseur\":\"$nom\",\"Utilisateur\":\"identifiant\"}"
  export "RCLONE_${env}_AUTH_URL=http://127.0.0.1:5718/oui" "RCLONE_${env}_TOKEN_URL=http://127.0.0.1:5718/jeton"
  r=$(export FAUX_INTERNET=oui SSL_CERT_FILE="$t/net.pem" PATH="$t/navigateur:$PATH" HTTPS_PROXY=http://127.0.0.1:5719 https_proxy=http://127.0.0.1:5719; pc PC-A compte Fichiers secret)
  contient "$r" CONNECTE
  r=$(export SSL_CERT_FILE="$t/net.pem" HTTPS_PROXY=http://127.0.0.1:5719 https_proxy=http://127.0.0.1:5719; rc PC-A lsf cnx:Fichiers 2>/dev/null); contient "$r" note.txt; contient "$r" "$attendu"
  [ "$nom" = OneDrive ] || continue
  # Aucun dossier .cirrova dans ce compte tout neuf : le premier PC qui se signale doit le créer.
  reseau() { SSL_CERT_FILE="$t/net.pem" HTTPS_PROXY=http://127.0.0.1:5719 https_proxy=http://127.0.0.1:5719 "$@"; }
  r=$(reseau pc PC-A publier Fichiers); absent "$r" ERREUR
  contient "$(reseau pc PC-A lire Fichiers)" "PC PC-A 9.9.9"
done
[ "$echecs" = 0 ] || tail -40 "$t/internet.log"

[ "$echecs" = 0 ] && echo "Tout est bon." || { echo "$echecs échec(s)."; exit 1; }
