#!/usr/bin/env bash
# Rebuilds app/src/main/assets/blocklist.bin from upstream hosts lists.
# Needs: curl, JDK 8+, and a built core module (./gradlew :core:classes).
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p tools/lists
curl -fsSL -o tools/lists/stevenblack-hosts.txt \
  https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts
java -cp core/build/classes/java/main app.lightest.tvbrowser.core.BlocklistTool \
  app/src/main/assets/blocklist.bin tools/lists/*.txt
