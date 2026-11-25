#!/usr/bin/env bash
# Refresh the Asciidoctor corpus under upstream/asciidoctor/.
#
# We track Asciidoctor's main branch and check against its latest release. Neither ships a golden
# corpus, so this makes one: it runs their test suite with a recorder, renders every document it
# saw with both versions, and adds the examples of asciidoctor-doctest.
#
#   scripts/sync-asciidoctor.sh            # rebuild at the pinned commits
#   scripts/sync-asciidoctor.sh --latest   # move the pins to main and the newest release
#
# Needs ruby with nokogiri and minitest, and the network. It runs Asciidoctor's own tests.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
TOOLS="$ROOT_DIR/scripts/asciidoctor-corpus"
OUT="$ROOT_DIR/upstream/asciidoctor"
PINS="$OUT/pinned-commits.txt"
# Files that are recorded; the others test Ruby APIs, extensions, or other backends.
TESTS=(api attribute_list attributes blocks document helpers links lists options paragraphs parser
       paths preamble reader sections substitutions syntax_highlighter tables text)

WORK="$(cd "$(mktemp -d)" && pwd -P)"
trap 'rm -rf "$WORK"' EXIT
pin() { [ -s "$PINS" ] && awk -v r="$1" '$1 == r { print $2 }' "$PINS" || true; }

MAIN="" RELEASE="" DOCTEST=""
if [ "${1:-}" != --latest ]; then
  MAIN="$(pin main)"; RELEASE="$(pin release)"; DOCTEST="$(pin doctest)"
fi
git clone --quiet https://github.com/asciidoctor/asciidoctor.git "$WORK/main"
git clone --quiet https://github.com/asciidoctor/asciidoctor-doctest.git "$WORK/doctest"
[ -n "$RELEASE" ] || RELEASE="$(git -C "$WORK/main" tag --list 'v[0-9]*' --sort=-v:refname | grep -E '^v[0-9.]+$' | head -1)"
git -C "$WORK/main" worktree add --quiet --detach "$WORK/release" "$RELEASE"
[ -z "$MAIN" ] || git -C "$WORK/main" checkout --quiet --detach "$MAIN"
[ -z "$DOCTEST" ] || git -C "$WORK/doctest" checkout --quiet --detach "$DOCTEST"

mkdir -p "$WORK/home" "$WORK/base/test"
cp -R "$WORK/main/test/fixtures" "$WORK/base/test/fixtures"
for t in "${TESTS[@]}"; do
  # A failing test is theirs, usually a missing gem; what it parsed is recorded all the same.
  HOME="$WORK/home" RECORD_TO="$WORK/recorded.jsonl" \
    ruby -r "$TOOLS/record.rb" "$WORK/main/test/${t}_test.rb" --seed 1 >/dev/null 2>&1 || true
done
ruby "$TOOLS/build.rb" prepare "$WORK/recorded.jsonl" "$WORK/doctest" "$WORK/main/test" > "$WORK/prepared.jsonl"
for v in main release; do
  (cd "$WORK/base" && HOME=/home/user ruby "$TOOLS/render.rb" "$WORK/$v/lib" "$WORK/base" \
    < "$WORK/prepared.jsonl" > "$WORK/$v.jsonl" 2>/dev/null)
done
ruby "$TOOLS/build.rb" merge "$WORK/prepared.jsonl" "$WORK/main.jsonl" "$WORK/release.jsonl" "$OUT/corpus" "$WORK/base"

# Source code with Rouge, for the highlighter that stands in for it.
python3 -I "$TOOLS/highlight.py" 1 200 | ruby "$TOOLS/highlight.rb" "$WORK/main/lib" main > "$WORK/highlight.json"
ruby "$TOOLS/highlight.rb" "$WORK/release/lib" release "$WORK/highlight.json" > "$OUT/highlight.json"

rm -rf "$OUT/test" && mkdir -p "$OUT/test" && cp -R "$WORK/main/test/fixtures" "$OUT/test/fixtures"
cp "$WORK/main/LICENSE" "$OUT/LICENSE"
{ echo "main $(git -C "$WORK/main" rev-parse HEAD)"
  echo "release $RELEASE"
  echo "doctest $(git -C "$WORK/doctest" rev-parse HEAD)"; } > "$PINS"
cat "$PINS"
