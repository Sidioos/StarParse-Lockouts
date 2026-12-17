#!/usr/bin/env bash
set -euo pipefail

# Build starparse-client.jar without Maven. Requires:
#   JDK_HOME       - JDK 26 or later (javac + jar)
#   STARPARSE_LIBS - directory containing the StarParse r2 app/libs/*.jar files
#                    (JavaFX 26, Spring, H2, XStream, etc.)
OUT="${1:-build}"

if [[ -z "${JDK_HOME:-}" || -z "${STARPARSE_LIBS:-}" ]]; then
  echo "Usage: JDK_HOME=/path/to/jdk-26 STARPARSE_LIBS=/path/to/StarParse/app/libs $0 [out-dir]" >&2
  exit 2
fi
if [[ ! -x "$JDK_HOME/bin/javac" && ! -f "$JDK_HOME/bin/javac.exe" ]]; then
  echo "javac not found under JDK_HOME=$JDK_HOME" >&2
  exit 2
fi

# Convert MSYS paths to native Windows paths for javac/jar when git-bash is used.
npath() {
  if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi
}

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$OUT"
OUT_ABS="$(cd "$OUT" && pwd)"
cd "$ROOT"
rm -rf "$OUT_ABS/classes"
mkdir -p "$OUT_ABS/classes"
find starparse-shared/src/main/java starparse-client/src/main/java -name '*.java' > "$OUT_ABS/sources.txt"

JAVAC="$JDK_HOME/bin/javac"
[[ -f "$JAVAC.exe" ]] && JAVAC="$JAVAC.exe"
JAR="$JDK_HOME/bin/jar"
[[ -f "$JAR.exe" ]] && JAR="$JAR.exe"
N_OUT="$(npath "$OUT_ABS")"
N_LIBS="$(npath "$STARPARSE_LIBS")"

"$JAVAC" -encoding windows-1252 -cp "$N_LIBS/*" -d "$N_OUT/classes" @"$N_OUT/sources.txt"
cp -r "$ROOT/starparse-client/src/main/resources/." "$OUT_ABS/classes/"
"$JAR" --create --file "$N_OUT/starparse-client.jar" -C "$N_OUT/classes" .
echo "Built $OUT_ABS/starparse-client.jar"
