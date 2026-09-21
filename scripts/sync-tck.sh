#!/usr/bin/env bash
# Sync the official Eclipse AsciiDoc TCK into adoc-tck-tests/official-tck/repository.
#
# The clone is gitignored; this script is the single source of truth for syncing, and the commit
# it lands on is recorded in tck-commit.txt so conformance numbers are reproducible and an
# upstream bump is an explicit, reviewable change.
#
# gitlab.eclipse.org is blocked in some sandboxed environments, so the vendored copy under
# upstream/asciidoc-tck is used whenever it holds the commit being asked for, and as a fallback
# when the network is not there. Refresh that copy with scripts/vendor-upstream.sh.
set -euo pipefail

REPO_URL="${ASCIIDOC_TCK_URL:-https://gitlab.eclipse.org/eclipse/asciidoc-lang/asciidoc-tck.git}"
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
TCK_DIR="$ROOT_DIR/adoc-tck-tests/official-tck/repository"
COMMIT_FILE="$ROOT_DIR/adoc-tck-tests/official-tck/tck-commit.txt"
VENDORED_DIR="$ROOT_DIR/upstream/asciidoc-tck"
PINS_FILE="$ROOT_DIR/upstream/pinned-commits.txt"

VENDORED_COMMIT=""
if [ -d "$VENDORED_DIR" ] && [ -s "$PINS_FILE" ]; then
  VENDORED_COMMIT="$(awk '$1 == "asciidoc-tck" { print $2 }' "$PINS_FILE")"
fi

# Pin by exporting ASCIIDOC_TCK_COMMIT; defaults to whatever the file already records, else the
# vendored copy's commit, else main.
if [ -n "${ASCIIDOC_TCK_COMMIT:-}" ]; then
  TARGET_REF="$ASCIIDOC_TCK_COMMIT"
elif [ -s "$COMMIT_FILE" ]; then
  TARGET_REF="$(tr -d '[:space:]' < "$COMMIT_FILE")"
elif [ -n "$VENDORED_COMMIT" ]; then
  TARGET_REF="$VENDORED_COMMIT"
else
  TARGET_REF="origin/main"
fi

mkdir -p "$(dirname "$COMMIT_FILE")"

use_vendored() { # reason -> install the vendored copy and finish
  echo "$1; using the vendored copy at $VENDORED_COMMIT" >&2
  rm -rf "$TCK_DIR"
  mkdir -p "$(dirname "$TCK_DIR")"
  cp -R "$VENDORED_DIR" "$TCK_DIR"
  echo "$VENDORED_COMMIT" > "$COMMIT_FILE"
  report "$VENDORED_COMMIT"
  exit 0
}

report() { # commit -> say what was synced and how many tests came with it
  local count
  count="$(find "$TCK_DIR/tests" -name '*-input.adoc' 2>/dev/null | wc -l | tr -d ' ')"
  echo "Synced official TCK to $1 ($count tests)" >&2
}

if [ ! -d "$TCK_DIR/.git" ]; then
  if [ "$TARGET_REF" = "$VENDORED_COMMIT" ]; then
    use_vendored "Wanted the commit the repository already vendors"
  fi
  echo "Cloning the official TCK into $TCK_DIR" >&2
  if ! git clone "$REPO_URL" "$TCK_DIR"; then
    rm -rf "$TCK_DIR"
    if [ -n "$VENDORED_COMMIT" ]; then
      use_vendored "Could not reach gitlab.eclipse.org"
    fi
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
  git -C "$TCK_DIR" fetch origin || echo "Fetch failed; working with what is already cloned" >&2
fi

git -C "$TCK_DIR" checkout --detach "$TARGET_REF"

COMMIT="$(git -C "$TCK_DIR" rev-parse HEAD)"
echo "$COMMIT" > "$COMMIT_FILE"
report "$COMMIT"
