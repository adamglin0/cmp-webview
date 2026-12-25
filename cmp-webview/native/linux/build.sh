#!/usr/bin/env bash
set -euo pipefail

OUT_DIR="${1:-}"
if [[ -z "${OUT_DIR}" ]]; then
  echo "usage: build.sh <output-dir>" >&2
  exit 1
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ARCH="$(uname -m)"
case "${ARCH}" in
  aarch64|arm64) DEST="${OUT_DIR}/linux-arm64" ;;
  *) DEST="${OUT_DIR}/linux-x64" ;;
esac
mkdir -p "${DEST}"

if ! pkg-config --exists webkit2gtk-4.1 gtk+-3.0 x11; then
  echo "WebKitGTK/GTK/X11 development headers not found; skipping native Linux shim." >&2
  exit 0
fi

if [[ -z "${JAVA_HOME:-}" ]]; then
  if command -v java >/dev/null 2>&1; then
    JAVA_BIN="$(readlink -f "$(command -v java)")"
    JAVA_HOME="$(dirname "$(dirname "${JAVA_BIN}")")"
  else
    echo "JAVA_HOME must point to a JDK" >&2
    exit 1
  fi
fi

JNI_INCLUDES="-I${JAVA_HOME}/include -I${JAVA_HOME}/include/linux"

# shellcheck disable=SC2086
cc -shared -fPIC -O2 \
  ${JNI_INCLUDES} \
  -I"${ROOT}/include" \
  "${ROOT}/jni/cmp_webview_jni_common.c" \
  "${ROOT}/linux/cmp_webview_linux.c" \
  "${ROOT}/linux/cmp_webview_jni.c" \
  -o "${DEST}/libcmpwebview.so" \
  $(pkg-config --cflags --libs webkit2gtk-4.1 gtk+-3.0 x11) \
  -lpthread

echo "Built ${DEST}/libcmpwebview.so"
