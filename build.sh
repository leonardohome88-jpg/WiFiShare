#!/usr/bin/env bash
# Compila todo el ecosistema y deja los entregables en dist/.
#   - dist/WiFiShare-1.0.0.apk          (Android 5.0+ firmado)
#   - dist/WiFiShare-Setup-1.0.0.exe    (instalador de Windows 10/11 x64)
# Requisitos: JDK 17, Gradle 8, Android SDK 34 (ANDROID_HOME), .NET SDK 8 con WindowsDesktop, NSIS 3.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
VERSION=1.0.0
mkdir -p "$ROOT/dist"

echo "== Android"
(cd "$ROOT/android" && gradle -q :app:assembleRelease :app:lintRelease)
cp "$ROOT/android/app/build/outputs/apk/release/app-release.apk" "$ROOT/dist/WiFiShare-$VERSION.apk"

echo "== Windows"
(cd "$ROOT/windows" && dotnet test tests/WiFiShare.Core.Tests -c Release -v q -nologo \
  && dotnet publish src/WiFiShare.Desktop -c Release -r win-x64 --self-contained true -p:DebugType=none -o "$ROOT/build/win-x64")
(cd "$ROOT/windows/installer" && makensis -V2 -DSRC="$ROOT/build/win-x64" -DOUT="$ROOT/dist/WiFiShare-Setup-$VERSION.exe" WiFiShare.nsi)

echo "== Interoperabilidad Android ↔ Windows"
bash "$ROOT/tests/interop/run.sh"
ls -la "$ROOT/dist"
