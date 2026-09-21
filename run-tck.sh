#!/usr/bin/env bash
# Run the OFFICIAL Eclipse AsciiDoc TCK harness against this implementation.
#
# This is the source of truth for conformance. The in-process fixture replay
# (adoc-tck-tests) is only a fast inner development loop.
#
# Env:
#   TCK_LOCATIONS=true   emit ASG source locations (off by default: when the output carries no
#                        location keys at all, the harness compares with locations stripped)
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
TCK_DIR="$ROOT_DIR/adoc-tck-tests/official-tck/repository"
ADAPTER_JAR="$ROOT_DIR/adoc-tck-adapter/target/adoc-tck-adapter-all.jar"

if ! command -v node >/dev/null 2>&1; then
  echo "ERROR: Node.js >= 20 is required by the official TCK harness." >&2
  exit 1
fi
NODE_MAJOR="$(node --version | sed 's/^v\([0-9]*\).*/\1/')"
if [ "$NODE_MAJOR" -lt 20 ]; then
  echo "ERROR: Node.js >= 20 required, found $(node --version)." >&2
  exit 1
fi

if [ ! -d "$TCK_DIR/tests" ]; then
  "$ROOT_DIR/scripts/sync-tck.sh"
fi
if [ ! -d "$TCK_DIR/harness/node_modules" ]; then
  (cd "$TCK_DIR/harness" && npm ci --no-audit --no-fund)
fi

echo "Building the TCK adapter..." >&2
(cd "$ROOT_DIR" && mvn -B -q -pl adoc-tck-adapter -am package -DskipTests)

cat > "$ROOT_DIR/adoc-tck-adapter/target/adapter" <<ADAPTER
#!/usr/bin/env bash
exec java -jar "$ADAPTER_JAR"
ADAPTER
chmod +x "$ROOT_DIR/adoc-tck-adapter/target/adapter"

export ASCIIDOC_TCK_ADAPTER="$ROOT_DIR/adoc-tck-adapter/target/adapter"
cd "$TCK_DIR/harness"
exec npm test
