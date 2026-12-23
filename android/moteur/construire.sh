#!/usr/bin/env bash
# Fabrique le moteur (rclone 1.76.1 non modifié, voir main.go) pour chaque type de processeur demandé.
# Usage : construire.sh SORTIE [arm64-v8a] [x86_64]     Il faut : go, ANDROID_NDK_LATEST_HOME ou ANDROID_NDK_HOME.
# Android ne laisse une appli lancer un programme que depuis ses bibliothèques : d'où le nom librclone.so.
set -euo pipefail
sortie=$(realpath -m "$1"); shift
cd "$(dirname "$0")"
export GOTOOLCHAIN=go1.27.5 GOOS=android CGO_ENABLED=1
ndk=${ANDROID_NDK_LATEST_HOME:-$ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin
for abi in "$@"; do
  case $abi in
    arm64-v8a) export GOARCH=arm64 CC=$ndk/aarch64-linux-android29-clang ;;
    x86_64) export GOARCH=amd64 CC=$ndk/x86_64-linux-android29-clang ;;
    *) echo "Processeur inconnu : $abi"; exit 1 ;;
  esac
  mkdir -p "$sortie/$abi"
  # Pages de 16 Ko : demandées par les téléphones récents.
  go build -trimpath -ldflags "-s -w -X github.com/rclone/rclone/fs.Version=v1.76.1 -extldflags=-Wl,-z,max-page-size=16384" -o "$sortie/$abi/librclone.so" .
done
ls -l "$sortie"/*/
