#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
source_dir="$root/../desktop/src/viska/core/proofread/prompts"
mkdir -p "$root/android/app/src/main/assets/prompts"
cp "$source_dir/sv.json" "$source_dir/en.json" "$root/android/app/src/main/assets/prompts/"
