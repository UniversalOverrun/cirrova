#!/bin/bash
# Refabrique le rclone corrigé de Cirrova (Linux, Go 1.27.5 ; même empreinte à chaque fois).
# Usage : ./construire.sh [dossier de sortie]
# Tests : copier remplacement_test.go dans vfs/ des sources corrigées, puis « ZHC=0 go test ./vfs -run TestZ ».
set -euo pipefail
ici="$(cd "$(dirname "$0")" && pwd)"; sortie="$(mkdir -p "${1:-$ici}" && cd "${1:-$ici}" && pwd)"
export GOTOOLCHAIN=go1.27.5
t="$(mktemp -d)"; cd "$t"
go mod init tmp >/dev/null 2>&1
src="$(go mod download -json github.com/rclone/rclone@v1.76.1 | sed -n 's/.*"Dir": "\(.*\)".*/\1/p')"
cp -r "$src" src && chmod -R u+w src && cd src
patch -p1 < "$ici/correctif-rclone-1.76.1.patch"
CGO_ENABLED=0 GOOS=windows GOARCH=amd64 go build -trimpath -tags cmount \
  -ldflags "-s -w -X github.com/rclone/rclone/fs.Version=v1.76.1-cirrova1" -o "$sortie/rclone.exe" .
sha256sum "$sortie/rclone.exe"
echo "Puis : gzip -9 -n -c rclone.exe > ../source/rclone/rclone-corrige.exe.gz et reporter l'empreinte (en majuscules) dans RcloneCorrige.cs"
