#!/usr/bin/env bash
# Le moteur de l'appli et les services autres que S3, sur un PC : vrai code Java de l'appli, vrais serveurs locaux.
# Usage (Linux, root) : moteur.sh RCLONE android.jar json.jar
# Il faut : go, java, samba, openssl, ssh-keygen, azurite et python3 (pyftpdlib, pyopenssl) dans le PATH.
set -euo pipefail
export LC_ALL=C.UTF-8
ici=$(cd "$(dirname "$0")" && pwd); comptes=$ici/../../tests/comptes
rclone=$(realpath "$1"); android=$(realpath "$2"); json=$(realpath "$3")
t=$(mktemp -d); chmod 755 "$t"; pids=()
trap 'kill "${pids[@]}" 2>/dev/null || true; [ ! -s "$t/smbd.pid" ] || kill "$(cat "$t/smbd.pid")" 2>/dev/null || true; rm -rf "$t"' EXIT
(cd "$ici/../moteur" && GOTOOLCHAIN=go1.27.5 CGO_ENABLED=0 go build -o "$t/moteur" .) & m=$!
mkdir -p "$t"/{classes,disque/"Mes docs",disque/ftp,disque/dav,disque/cle,disque/public/"Sous dossier",azure,comptes}
javac -nowarn -Xlint:-options -encoding UTF-8 -cp "$json:$android" -sourcepath "$ici/../src" -d "$t/classes" "$ici/TestCompte.java"
wait $m

mdp='p@ss é"1'
fond() { "$@" >>"$t/serveurs.log" 2>&1 & pids+=($!); }
attendre() { for i in $(seq 80); do (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null && return; sleep 0.25; done; echo "ÉCHEC   rien n'écoute sur le port $1"; tail "$t/serveurs.log"; exit 1; }
ssh-keygen -q -t ed25519 -N 'phrase 1' -f "$t/ssh"; ssh-keygen -q -t ed25519 -N '' -f "$t/hote1"; ssh-keygen -q -t ed25519 -N '' -f "$t/hote2"
fond "$rclone" serve sftp "$t/disque" --addr 127.0.0.1:5801 --user essai --pass "$mdp"
fond "$rclone" serve sftp "$t/disque" --addr 127.0.0.1:5803 --user essai --authorized-keys "$t/ssh.pub"
fond "$rclone" serve ftp "$t/disque" --addr 127.0.0.1:5811 --passive-port 5820-5860 --user essai --pass "$mdp"
fond "$rclone" serve webdav "$t/disque" --addr 127.0.0.1:5812 --user essai --pass "$mdp"
fond azurite-blob --silent --skipApiVersionCheck --location "$t/azure" --blobPort 5815
fond python3 "$comptes/faux-service.py" 5818
openssl req -x509 -newkey rsa:2048 -nodes -keyout "$t/net.cle" -out "$t/net.pem" -days 2 -subj /CN=essai -addext subjectAltName=DNS:graph.microsoft.com,DNS:www.googleapis.com 2>/dev/null
keytool -importcert -noprompt -alias essai -file "$t/net.pem" -keystore "$t/net.p12" -storetype PKCS12 -storepass essai1 2>/dev/null
fond python3 "$comptes/faux-internet.py" 5819 "$t/net.pem" "$t/net.cle"
id essai-smb >/dev/null 2>&1 || useradd -M essai-smb
chown -R essai-smb "$t/disque"; mkdir "$t/samba"
cat >"$t/smb.conf" <<S
[global]
smb ports = 5813
interfaces = lo
private dir = $t/samba
state directory = $t/samba
lock directory = $t/samba
cache directory = $t/samba
ncalrpc dir = $t/samba
pid directory = $t
[public]
path = $t/disque/public
read only = no
S
printf '%s\n%s\n' "$mdp" "$mdp" | smbpasswd -c "$t/smb.conf" -s -a essai-smb >/dev/null
setsid smbd -s "$t/smb.conf" -D -l "$t/samba" >/dev/null 2>&1
for p in 5801 5803 5811 5812 5813 5815 5818 5819; do attendre $p; done

# Le même serveur SFTP, remplacé par un autre quand TestCompte le demande.
usurpateur() { local p; "$rclone" serve sftp "$t/disque" --addr 127.0.0.1:5802 --user essai --pass "$mdp" --key "$t/hote1" & p=$!; trap 'kill $p' EXIT TERM
  while [ ! -e "$t/signal" ]; do sleep 0.1; done; kill $p; wait $p || true
  "$rclone" serve sftp "$t/disque" --addr 127.0.0.1:5802 --user essai --pass "$mdp" --key "$t/hote2" & p=$!; attendre 5802; rm "$t/signal"; wait $p; }
usurpateur >>"$t/serveurs.log" 2>&1 & pids+=($!); attendre 5802

for s in DRIVE DROPBOX BOX ONEDRIVE; do export "RCLONE_${s}_AUTH_URL=http://127.0.0.1:5818/oui" "RCLONE_${s}_TOKEN_URL=http://127.0.0.1:5818/jeton"; done
cle='Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw=='
essai() { java ${proxy:-} -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$t/classes:$json:$android" app.cirrova.TestCompte "$t/moteur" "$t/comptes/$1" "${@:2}" >"$t/$1.txt" 2>&1; }
# Chacun son moteur : en même temps. La connexion par le navigateur utilise toujours le même port : à la suite.
suites=(sftp ftp webdav smb azure navigateur)
essai sftp "service=Sftp,port=5801,utilisateur=essai,secret=$mdp,racine=Mes docs,faux=oui" \
  "titre=SFTP avec une clé,service=Sftp,port=5803,utilisateur=essai,cle=$t/ssh,phrase=phrase 1,racine=/cle" \
  "titre=SFTP usurpé,service=Sftp,port=5802,utilisateur=essai,secret=$mdp,usurpe=$t/signal" & a=($!)
essai ftp "service=Ftp,port=5811,utilisateur=essai,secret=$mdp,racine=ftp,faux=oui" & a+=($!)
essai webdav "service=WebDav,hote=http://127.0.0.1:5812/dav,utilisateur=essai,secret=$mdp,faux=oui" & a+=($!)
essai smb "service=Smb,port=5813,utilisateur=essai-smb,secret=$mdp,racine=public/Sous dossier,faux=oui" & a+=($!)
essai azure "service=Azure,hote=http://127.0.0.1:5815/devstoreaccount1,utilisateur=devstoreaccount1,secret=$cle" & a+=($!)
navigateur() {
  export SSL_CERT_FILE="$t/net.pem" HTTPS_PROXY=http://127.0.0.1:5819 https_proxy=http://127.0.0.1:5819
  proxy="-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=5819 -Djavax.net.ssl.trustStore=$t/net.p12 -Djavax.net.ssl.trustStoreType=PKCS12 -Djavax.net.ssl.trustStorePassword=essai1"
  essai navigateur service=GoogleDrive,utilisateur=id,secret=secret,contenu=Budget.link.html service=OneDrive,contenu=Photos/été.jpg service=Dropbox service=Box && RCLONE_BOX_AUTH_URL=http://127.0.0.1:5818/non essai refus "titre=Refus,service=Box,refus=oui"; }
navigateur & a+=($!)
echecs=0
for i in "${!suites[@]}"; do wait "${a[$i]}" || { echecs=$((echecs+1)); echo "ÉCHEC   suite ${suites[$i]}"; }; cat "$t/${suites[$i]}.txt"; done
[ "$echecs" = 0 ] && echo "Tout est bon." || { echo "$echecs suite(s) en échec."; exit 1; }
