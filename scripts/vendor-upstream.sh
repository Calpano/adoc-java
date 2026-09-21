#!/usr/bin/env bash
# Refresh the vendored Eclipse AsciiDoc sources under upstream/.
#
# The two directories are somebody else's repositories, committed here as plain files rather than
# cloned, so that an agent or a CI job without access to gitlab.eclipse.org can still read the spec
# and the TCK. This script is the only thing that writes them: it clones each repository into a
# temporary directory, checks out the pinned commit and replaces the vendored tree with the result.
#
# The pins live in upstream/pinned-commits.txt and are rewritten here, so bumping upstream is an
# explicit, reviewable change. To move to the tip of a repository, pass a ref:
#
#   scripts/vendor-upstream.sh asciidoc-lang=main
#   scripts/vendor-upstream.sh                    # re-vendor both at their pinned commits
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
UPSTREAM_DIR="${UPSTREAM_DIR:-$ROOT_DIR/upstream}"
PINS_FILE="$UPSTREAM_DIR/pinned-commits.txt"
BASE_URL="https://gitlab.eclipse.org/eclipse/asciidoc-lang"
REPOS=(asciidoc-lang asciidoc-tck)

pinned() { # repository -> the commit recorded for it, or nothing
  [ -s "$PINS_FILE" ] && awk -v r="$1" '$1 == r { print $2 }' "$PINS_FILE"
}

requested() { # repository -> the ref asked for on the command line, or nothing
  local repo="$1" arg
  for arg in ${ARGS[@]+"${ARGS[@]}"}; do
    [ "${arg%%=*}" = "$repo" ] && printf '%s' "${arg#*=}"
  done
}

ARGS=("$@")
WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

for repo in "${REPOS[@]}"; do
  ref="$(requested "$repo")"
  [ -n "$ref" ] || ref="$(pinned "$repo")"
  [ -n "$ref" ] || ref=HEAD

  echo "Cloning $repo at $ref" >&2
  if ! git clone --quiet "$BASE_URL/$repo.git" "$WORK_DIR/$repo"; then
    cat >&2 <<MSG

Could not reach gitlab.eclipse.org to clone $repo.

The Eclipse Foundation's GitLab is what some sandboxed environments block, which is the
reason this content is vendored in the first place. Nothing has been changed; the vendored
copy under $UPSTREAM_DIR is still whatever it was.
MSG
    exit 1
  fi
  [ "$ref" = HEAD ] || git -C "$WORK_DIR/$repo" checkout --quiet --detach "$ref"

  commit="$(git -C "$WORK_DIR/$repo" rev-parse HEAD)"
  rm -rf "$WORK_DIR/$repo/.git"

  mkdir -p "$UPSTREAM_DIR"
  rm -rf "$UPSTREAM_DIR/$repo"
  mv "$WORK_DIR/$repo" "$UPSTREAM_DIR/$repo"
  echo "Vendored $repo at $commit" >&2

  printf '%s %s\n' "$repo" "$commit" >> "$WORK_DIR/pins"
done

sort -o "$WORK_DIR/pins" "$WORK_DIR/pins"
mv "$WORK_DIR/pins" "$PINS_FILE"
echo "Pins written to $PINS_FILE" >&2
