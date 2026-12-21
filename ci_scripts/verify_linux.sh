#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VARIANT="${WINGMATE_CORE_VARIANT:-debugStatic}"
GRADLE_TASK=":linuxApp:bindings:linkDebugStaticLinuxX64"
if [[ "$VARIANT" == "releaseStatic" ]]; then
  GRADLE_TASK=":linuxApp:bindings:linkReleaseStaticLinuxX64"
  CMAKE_BUILD_TYPE="${CMAKE_BUILD_TYPE:-Release}"
else
  CMAKE_BUILD_TYPE="${CMAKE_BUILD_TYPE:-Debug}"
fi

echo "==> [1/5] Checking KMP module graph"
"$ROOT_DIR/gradlew" checkModuleGraph --console=plain

echo "==> [2/5] Testing Kotlin/Native Linux bindings (JVM + linuxX64) and linking libwingmate_core.a"
"$ROOT_DIR/gradlew" :linuxApp:bindings:jvmTest :linuxApp:bindings:linuxX64Test "$GRADLE_TASK" --console=plain

echo "==> [3/5] Linting QML sources with qmllint"
QMLLINT="$(command -v qmllint6 || command -v qmllint || true)"
if [[ -z "$QMLLINT" ]]; then
  if [[ "${WINGMATE_ALLOW_NO_QMLLINT:-0}" == "1" ]]; then
    echo "WARNING: qmllint6/qmllint not found; skipping QML lint (WINGMATE_ALLOW_NO_QMLLINT=1)" >&2
  else
    echo "ERROR: qmllint6/qmllint not found. Install Qt6 QML tools or set WINGMATE_ALLOW_NO_QMLLINT=1." >&2
    exit 1
  fi
else
  QML_IMPORT_DIR=""
  for cand in /usr/lib64/qt6/qml /usr/lib/x86_64-linux-gnu/qt6/qml /usr/lib/qt6/qml; do
    if [[ -d "$cand" ]]; then QML_IMPORT_DIR="$cand"; break; fi
  done
  "$QMLLINT" ${QML_IMPORT_DIR:+-I "$QML_IMPORT_DIR"} --unqualified disable \
    "$ROOT_DIR"/linuxApp/qml/Main.qml \
    "$ROOT_DIR"/linuxApp/qml/components/*.qml \
    "$ROOT_DIR"/linuxApp/qml/pages/*.qml \
    "$ROOT_DIR"/linuxApp/qml/pages/settings/*.qml \
    "$ROOT_DIR"/linuxApp/qml/dialogs/*.qml
fi

echo "==> [4/5] Configuring & building C++/Qt6/Kirigami Wingmate KDE app"
BUILD_DIR="$ROOT_DIR/linuxApp/build"
cmake -S "$ROOT_DIR/linuxApp" -B "$BUILD_DIR" -G Ninja \
  -DCMAKE_BUILD_TYPE="$CMAKE_BUILD_TYPE" \
  -DWINGMATE_CORE_VARIANT="$VARIANT"
cmake --build "$BUILD_DIR"

echo "==> [5/5] Running C++/Qt6 unit tests (headless offscreen)"
QT_QPA_PLATFORM=offscreen ctest --test-dir "$BUILD_DIR" --output-on-failure

echo "All Linux KDE Wingmate checks passed! Binary: $BUILD_DIR/wingmate-kde"
