#!/usr/bin/env bash
# Copy the canonical Settled mode rules + shared test vectors from this repo (Android)
# into a ReloApp (iOS) checkout. Rules are edited ONLY here, then synced.
# Usage: scripts/sync_settled.sh ../ios-settled
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
ios="${1:?path to ReloApp checkout}"
cp "$here/android/app/src/main/assets/settled/es_rules.json" "$ios/GoThere/Settled/es_rules.json"
cp "$here/android/app/src/test/resources/settled/es_vectors.json" "$ios/GoThereTests/Fixtures/settled_es_vectors.json"
echo "synced rules + vectors to $ios"
