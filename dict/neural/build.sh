#!/bin/sh
# Rebuilds app/src/main/res/raw/{it,en}_net.bin from the files dict/build.sh leaves in its working directory.
# Needs a JDK and Python 3 with PyTorch and numpy; takes hours on a CPU, half of it for each language.
# Usage: dict/neural/build.sh working-directory [file...]
# The lines of the files, given with their full paths, are sentences to test on: they are left out of the training.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
raw="$here/../../app/src/main/res/raw"
cd "$1"
shift
mkdir -p classes
javac -d classes "$here/../Count.java" "$here/Prep.java"
for lang in it en; do
    java -Xmx4g -cp classes Prep $lang.txt.gz $lang.vocab 32000 $lang.u16 "$@"
    python3 "$here/train.py" $lang.u16 $lang.pt 1.2e8 8 bf16 # run again after a stop: it goes on from $lang.pt
    python3 "$here/export.py" $lang.pt $lang.vocab "$raw/${lang}_net.bin"
done
