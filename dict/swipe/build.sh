#!/bin/sh
# Rebuilds app/src/main/res/raw/swipe.bin, the network that reads swipes. Needs Python 3 with PyTorch and numpy, curl,
# about 3 GB of disk and hours on a CPU.
# Usage: dict/swipe/build.sh working-directory
set -eu
here=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$1"
cd "$1"
url=https://huggingface.co/datasets/futo-org/swipe.futo.org/resolve/d71bf5fd7f45b3e7c2ed2d76a21b0dbd3b4ba566/train.jsonl
[ -f swipes.jsonl ] || { curl -fL -r 0-2147483647 -o swipes.part "$url" && mv swipes.part swipes.jsonl; } # the first 2 GB are plenty
python3 "$here/prep.py" swipes.jsonl swipes.npz
python3 "$here/train.py" swipes.npz swipe.pt 6 # run again after a stop: it goes on from swipe.pt
python3 "$here/export.py" swipe.pt swipes.npz "$here/../../app/src/main/res/raw/swipe.bin"
