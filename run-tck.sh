#!/usr/bin/env bash
# Run the OFFICIAL Eclipse AsciiDoc TCK harness against this implementation.
#
# This is the source of truth for conformance. The in-process fixture replay
# (adoc-tck-tests) is only a fast inner development loop.
#
# The harness is the TCK's own Node program and has no runtime dependencies, so it is run
# straight out of the staged checkout with `node`. Nothing here needs the network: the TCK is
# committed under upstream/ and `npm ci` would only fetch the TCK's own dev tooling.
#
# Env:
#   TCK_LOCATIONS=false  suppress ASG source locations. When the output carries no location keys
#                        at all, the harness compares with locations stripped; that escape hatch
#                        is no longer needed — locations are on by default and all tests pass
#                        with them.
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

echo "Building the TCK adapter..." >&2
(cd "$ROOT_DIR" && mvn -B -q -pl adoc-tck-adapter -am package -DskipTests)

cat > "$ROOT_DIR/adoc-tck-adapter/target/adapter" <<ADAPTER
#!/usr/bin/env bash
exec java -jar "$ADAPTER_JAR"
ADAPTER
chmod +x "$ROOT_DIR/adoc-tck-adapter/target/adapter"

# The gate: every official test must pass. A run that reports a failure, or that reports no
# tests at all, fails this script -- so conformance can never silently regress.
LOG="$(mktemp)"
trap 'rm -f "$LOG"' EXIT
set +e
(cd "$TCK_DIR" && ASCIIDOC_TCK_ADAPTER="$ROOT_DIR/adoc-tck-adapter/target/adapter" \
  node harness/bin/asciidoc-tck.js cli \
    --adapter-command "$ROOT_DIR/adoc-tck-adapter/target/adapter") 2>&1 | tee "$LOG"
STATUS="${PIPESTATUS[0]}"
set -e

PASS="$(sed -n 's/^.*[[:space:]]pass \([0-9]*\)$/\1/p' "$LOG" | tail -1)"
FAIL="$(sed -n 's/^.*[[:space:]]fail \([0-9]*\)$/\1/p' "$LOG" | tail -1)"
echo "Official TCK: ${PASS:-?} passed, ${FAIL:-?} failed" >&2

if [ "$STATUS" -ne 0 ] || [ -z "${PASS:-}" ] || [ "${FAIL:-1}" -ne 0 ] || [ "$PASS" -eq 0 ]; then
  echo "ERROR: the official TCK run is not clean." >&2
  exit 1
fi
