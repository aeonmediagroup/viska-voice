#!/bin/sh
# Source: desktop/src/viska/data/hallucinations.json (sibling repository).
set -eu
here=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cp "$here/../../desktop/src/viska/data/hallucinations.json" "$here/../android/app/src/main/assets/hallucinations.json"
