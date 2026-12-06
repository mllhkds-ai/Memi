#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [[ ! -f keystore.properties ]]; then
  echo "缺少 keystore.properties；release 包需要签名配置。" >&2
  exit 1
fi

VERSION="$(sed -n 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"\([^"]*\)".*/\1/p' androidApp/build.gradle.kts | head -n1)"
if [[ -z "${VERSION:-}" ]]; then
  echo "无法从 androidApp/build.gradle.kts 读取 versionName。" >&2
  exit 1
fi

if [[ "${1:-}" != "--skip-build" ]]; then
  ./gradlew :androidApp:assembleRelease --console=plain
fi

apks=(androidApp/build/outputs/apk/release/*.apk)
if [[ ! -e "${apks[0]:-}" ]]; then
  echo "没有找到 release APK。" >&2
  exit 1
fi

mkdir -p dist
TARGET="dist/Memi-v${VERSION}.apk"
cp -f "${apks[0]}" "$TARGET"

if command -v sha256sum >/dev/null 2>&1; then
  (cd dist && sha256sum "$(basename "$TARGET")" > "$(basename "$TARGET").sha256")
elif command -v shasum >/dev/null 2>&1; then
  (cd dist && shasum -a 256 "$(basename "$TARGET")" > "$(basename "$TARGET").sha256")
else
  echo "没有找到 sha256sum 或 shasum。" >&2
  exit 1
fi

echo
echo "Release APK: $TARGET"
echo "Version:     $VERSION"
echo "Size:        $(du -h "$TARGET" | cut -f1)"
echo "Checksum:    $TARGET.sha256"
