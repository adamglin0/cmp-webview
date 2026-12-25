#!/usr/bin/env bash
set -euo pipefail
OUT_DIR="${1:?usage: build.sh <output-dir>}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ARCH="${CMP_WEBVIEW_MAC_ARCH:-$(uname -m)}"
case "${ARCH}" in
  arm64|aarch64) DEST="${OUT_DIR}/macos-arm64"; CLANG_ARCH="arm64" ;;
  x86_64|x64) DEST="${OUT_DIR}/macos-x64"; CLANG_ARCH="x86_64" ;;
  *) DEST="${OUT_DIR}/macos-x64"; CLANG_ARCH="${ARCH}" ;;
esac
mkdir -p "${DEST}"

if [[ -z "${JAVA_HOME:-}" ]]; then
  if command -v /usr/libexec/java_home >/dev/null 2>&1; then
    JAVA_HOME="$(/usr/libexec/java_home)"
  else
    echo "JAVA_HOME must point to a JDK" >&2
    exit 1
  fi
fi

clang -shared -fPIC -O2 -fobjc-arc -arch "${CLANG_ARCH}" \
  -I"${JAVA_HOME}/include" -I"${JAVA_HOME}/include/darwin" -I"${ROOT}/include" \
  "${ROOT}/jni/cmp_webview_jni_common.c" \
  "${ROOT}/macos/cmp_webview_mac.m" \
  -x objective-c "${ROOT}/macos/cmp_webview_jni_mac.c" -x none \
  -framework Cocoa -framework WebKit -framework QuartzCore -framework CoreGraphics \
  -Wl,-undefined,dynamic_lookup \
  -o "${DEST}/libcmpwebview.dylib"
echo "Built ${DEST}/libcmpwebview.dylib"
