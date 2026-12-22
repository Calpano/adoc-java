#!/usr/bin/env bash
# Compare adoc-asciidoctor with Asciidoctor itself, HTML and log messages, over random documents.
#
#   scripts/asciidoctor-fuzz/fuzz.sh [SEED] [HOW_MANY]
#
# The documents are fragments of the corpus, spliced together and damaged. Both versions are the ones
# upstream/asciidoctor/pinned-commits.txt names. Needs ruby, python3, the network, and the modules
# compiled (mvn -q test-compile). What differs goes to scripts/asciidoctor-corpus/found.json.
set -euo pipefail

SEED="${1:-$RANDOM}" COUNT="${2:-20000}"
TOOLS="$(cd "$(dirname "$0")" && pwd)"
ROOT_DIR="$(cd "$TOOLS/../.." && pwd)"
CORPUS="$ROOT_DIR/upstream/asciidoctor"
WORK="$(cd "$(mktemp -d)" && pwd -P)"
trap 'rm -rf "$WORK"' EXIT
pin() { awk -v r="$1" '$1 == r { print $2 }' "$CORPUS/pinned-commits.txt"; }

git clone --quiet https://github.com/asciidoctor/asciidoctor.git "$WORK/main"
git -C "$WORK/main" worktree add --quiet --detach "$WORK/release" "$(pin release)"
git -C "$WORK/main" checkout --quiet --detach "$(pin main)"
CLASSES="$ROOT_DIR/adoc-asciidoctor/target/classes"
JACKSON="$(sed -n 's:.*<jackson.version>\(.*\)</jackson.version>.*:\1:p' "$ROOT_DIR/pom.xml")"
M2="$HOME/.m2/repository"
for jar in databind core; do
  CLASSES="$CLASSES:$M2/tools/jackson/core/jackson-$jar/$JACKSON/jackson-$jar-$JACKSON.jar"
done
# The annotations have a version of their own, which the BOM names.
ANNOTATIONS="$(sed -n 's:.*<jackson.version.annotations>\(.*\)</jackson.version.annotations>.*:\1:p' "$M2/tools/jackson/jackson-bom/$JACKSON/jackson-bom-$JACKSON.pom")"
CLASSES="$CLASSES:$M2/com/fasterxml/jackson/core/jackson-annotations/$ANNOTATIONS/jackson-annotations-$ANNOTATIONS.jar"
python3 "$TOOLS/generate.py" "$CORPUS/corpus" "$SEED" "$COUNT" > "$WORK/documents.json"
javac -cp "$CLASSES" -d "$WORK/classes" "$TOOLS/Convert.java"
java -Xss8m -cp "$CLASSES:$WORK/classes" Convert "$WORK/documents.json" "$WORK/ours.json" "$CORPUS"
echo "seed $SEED"
for v in main release; do
  ruby "$TOOLS/compare.rb" "$WORK/$v/lib" "$WORK/documents.json" "$WORK/ours.json" "$CORPUS" $v 2>/dev/null
done
