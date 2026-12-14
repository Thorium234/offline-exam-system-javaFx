#!/usr/bin/env bash
# Build the Thorium Exam Analysis Windows installer (.exe) locally, from Git Bash.
#
#   cd ~/Desktop/programming/offline-exam-system-javaFx
#   bash scripts/build-windows-exe.sh
#
# Requires: JDK 17 (with jpackage), Maven, and Inno Setup 6.
set -euo pipefail

VERSION="$(sed -n 's:.*<version>\([0-9][0-9.]*\)</version>.*:\1:p' pom.xml | head -1)"
[ -n "$VERSION" ] || { echo "ERROR: could not read <version> from pom.xml" >&2; exit 1; }
MAIN_JAR="exam-analysis-$VERSION.jar"
APP_NAME="Thorium Exam Analysis"

echo "==> Version $VERSION"

echo "==> Checking the toolchain"
command -v java >/dev/null || { echo "ERROR: java not on PATH" >&2; exit 1; }
command -v mvn  >/dev/null || { echo "ERROR: mvn not on PATH" >&2; exit 1; }
command -v jpackage >/dev/null || {
  echo "ERROR: jpackage not on PATH. It ships with JDK 17 - point JAVA_HOME at a full JDK, not a JRE." >&2; exit 1; }
java -version 2>&1 | head -1

ISCC="/c/Program Files (x86)/Inno Setup 6/ISCC.exe"
if [ ! -f "$ISCC" ]; then
  echo "ERROR: Inno Setup 6 not found at: $ISCC" >&2
  echo "       Install it from https://jrsoftware.org/isdl.php then re-run." >&2
  exit 1
fi

echo "==> 1/6  Cleaning"
rm -rf target/lib target/jpackage-input target/dist target/installer

echo "==> 2/6  Building and testing"
mvn -B clean package

echo "==> 3/6  Collecting runtime dependencies"
mvn -B dependency:copy-dependencies "-DoutputDirectory=target/lib" "-DincludeScope=runtime"

# JavaFX ships per-platform jars; the Windows ones are required or the app dies
# at startup with "no javafx in java.library.path".
if ! ls target/lib/javafx-graphics-*-win.jar >/dev/null 2>&1; then
  echo "     Windows JavaFX jars missing - fetching them explicitly"
  for m in base graphics controls fxml; do
    mvn -B -q dependency:copy "-Dartifact=org.openjfx:javafx-$m:17.0.6:jar:win" "-DoutputDirectory=target/lib"
  done
  ls target/lib/javafx-graphics-*-win.jar >/dev/null 2>&1 || {
    echo "ERROR: still no Windows JavaFX jars in target/lib" >&2; exit 1; }
fi

echo "==> 4/6  Staging the jpackage input"
# The thin jar, not the shaded one: shading JavaFX strips the per-platform layout
# it needs to locate native libraries.
mkdir -p target/jpackage-input
cp "target/original-$MAIN_JAR" "target/jpackage-input/$MAIN_JAR"
cp target/lib/*.jar target/jpackage-input/
echo "     $(ls target/jpackage-input | wc -l) jars staged"

echo "==> 5/6  Building the app image with jpackage"
jpackage --type app-image \
  --name "$APP_NAME" \
  --app-version "$VERSION" \
  --input target/jpackage-input \
  --main-jar "$MAIN_JAR" \
  --main-class com.zaraki.exams.Launcher \
  --dest target/dist
[ -f "target/dist/$APP_NAME/$APP_NAME.exe" ] || {
  echo "ERROR: jpackage produced no launcher exe" >&2; exit 1; }

echo "==> 6/6  Compiling the installer"
"$ISCC" "/DAppVersion=$VERSION" "/DInputDir=$(pwd -W)\\target\\dist\\$APP_NAME" "installer/exam-system.iss"

EXE="$(ls target/installer/*.exe 2>/dev/null | head -1)"
[ -n "$EXE" ] || { echo "ERROR: no .exe produced" >&2; exit 1; }

echo
echo "Done:"
echo "  $EXE  ($(du -h "$EXE" | cut -f1))"
echo
echo "Double-click it to install, or run it in place to test."
echo "Unpacked app (no installer): target/dist/$APP_NAME/$APP_NAME.exe"
