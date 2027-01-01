#!/bin/sh
# Rebuilds app/src/main/res/raw/{it,en}.bin. Needs a JDK, Python 3, hunspell and about 2 GB of disk; takes minutes.
# Usage: dict/build.sh working-directory
# Text: OpenSubtitles 2018, from OPUS (https://opus.nlpl.eu). Spelling: the LibreOffice dictionaries.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
raw="$here/../app/src/main/res/raw"
mkdir -p "$1" "$raw"
cd "$1"
opus=https://object.pouta.csc.fi/OPUS-OpenSubtitles/v2018/mono
libre=https://raw.githubusercontent.com/LibreOffice/dictionaries/master
# get file url [curl options]: an interrupted download leaves only a .part, never a file that looks complete.
get() {
    [ -f "$1" ] && return
    out=$1 url=$2
    shift 2
    curl -fL "$@" -o "$out.part" "$url"
    mv "$out.part" "$out"
}
get it.txt.gz $opus/it.txt.gz
get en.txt.gz $opus/en.txt.gz -r 0-1100000000 # the first third is plenty
for d in it_IT/it_IT en/en_US en/en_GB; do
    for e in aff dic; do get "${d#*/}.$e" "$libre/$d.$e"; done
done
for l in it:it_IT:84 "en:en_US,$PWD/en_GB:165"; do # the last: see Kept.worth in Count.java
    lang=${l%%:*} hunspell=${l#*:}
    java -Xmx5g "$here/Count.java" tokens $lang.txt.gz $lang.tokens
    python3 "$here/vocab.py" "$here/$lang.json" $lang.tokens "$PWD/${hunspell%:*}" > $lang.vocab
    java -Xmx5g "$here/Count.java" ngrams $lang.txt.gz $lang.vocab "$raw/$lang.bin" ${l##*:}
done
