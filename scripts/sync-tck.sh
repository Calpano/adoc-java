#!/usr/bin/env bash
# Sync the official Eclipse AsciiDoc TCK into adoc-tck-tests/official-tck/repository.
#
# The clone is gitignored; this script is the single source of truth for syncing, and the commit
# it lands on is recorded in tck-commit.txt so conformance numbers are reproducible and an
# upstream bump is an explicit, reviewable change.
set -euo pipefail

REPO_URL="${ASCIIDOC_TCK_URL:-https://gitlab.eclipse.org/eclipse/asciidoc-lang/asciidoc-tck.git}"
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
TCK_DIR="$ROOT_DIR/adoc-tck-tests/official-tck/repository"
COMMIT_FILE="$ROOT_DIR/adoc-tck-tests/official-tck/tck-commit.txt"

# Pin by exporting ASCIIDOC_TCK_COMMIT; defaults to whatever the file already records, else main.
if [ -n "${ASCIIDOC_TCK_COMMIT:-}" ]; then
  TARGET_REF="$ASCIIDOC_TCK_COMMIT"
elif [ -s "$COMMIT_FILE" ]; then
  TARGET_REF="$(tr -d '[:space:]' < "$COMMIT_FILE")"
else
  TARGET_REF="origin/main"
fi

mkdir -p "$(dirname "$COMMIT_FILE")"

if [ ! -d "$TCK_DIR/.git" ]; then
  echo "Cloning the official TCK into $TCK_DIR" >&2
  if ! git clone "$REPO_URL" "$TCK_DIR"; then
    cat >&2 <<'MSG'

Could not reach gitlab.eclipse.org.

The TCK lives on the Eclipse Foundation's GitLab, which some sandboxed
environments block. Allow gitlab.eclipse.org in the network policy, or clone the
repository by hand into adoc-tck-tests/official-tck/repository.
MSG
    exit 1
  fi
else
  echo "Fetching official TCK updates" >&2
  git -C "$TCK_DIR" fetch origin
fi

git -C "$TCK_DIR" checkout --detach "$TARGET_REF"

COMMIT="$(git -C "$TCK_DIR" rev-parse HEAD)"
echo "$COMMIT" > "$COMMIT_FILE"

TEST_COUNT="$(find "$TCK_DIR/tests" -name '*-input.adoc' 2>/dev/null | wc -l | tr -d ' ')"
echo "Synced official TCK to $COMMIT ($TEST_COUNT tests)" >&2
