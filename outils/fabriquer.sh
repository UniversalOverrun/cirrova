#!/usr/bin/env bash
# Compile Cirrova et son installateur (sous Linux).
#   outils/fabriquer.sh VERSION DOSSIER_DE_SORTIE [options de dotnet publish…]
set -euo pipefail
racine=$(cd "$(dirname "$0")/.." && pwd)
version=$1
mkdir -p "$2"
sortie=$(cd "$2" && pwd)
shift 2
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
dotnet publish "$racine/source/Cirrova.csproj" -c Release -o "$temp" -p:Version="$version" "$@"
cd "$racine/installateur"
makensis -V2 "-DVERSION=$version" "-DEXE=$temp/Cirrova.exe" "-DSORTIE=$sortie/Cirrova-Installateur-$version.exe" cirrova.nsi
