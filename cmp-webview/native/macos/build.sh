#!/usr/bin/env bash
set -euo pipefail
OUT_DIR="${1:?usage: build.sh <output-dir>}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ARCH="$(uname -m)"
case "${ARCH}" in
  arm64) DEST="${OUT_DIR}/macos-arm64" ;;
  *) DEST="${OUT_DIR}/macos-x64" ;;
esac
mkdir -p "${DEST}"
JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home)}"
clang -shared -fPIC -O2 -fobjc-arc \
  -I"${JAVA_HOME}/include" -I"${JAVA_HOME}/include/darwin" -I"${ROOT}/include" \
  "${ROOT}/jni/cmp_webview_jni_common.c" \
  "${ROOT}/macos/cmp_webview_mac.m" \
  "${ROOT}/macos/cmp_webview_jni_mac.c" \
  -framework Cocoa -framework WebKit \
  -o "${DEST}/libcmpwebview.dylib"
echo "Built ${DEST}/libcmpwebview.dylib"
