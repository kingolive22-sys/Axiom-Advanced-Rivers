#!/usr/bin/env bash
# Dev-only: compiles the Minecraft-free generation engine with a plain JDK 25 and renders test rivers
# on a synthetic landscape to /tmp/<name>.png (no Minecraft, Fabric or Axiom needed).
#   ./devtools/run.sh forest FOREST_RIVER [seed]
#   ./devtools/run.sh braided BRAIDED
#   ./devtools/run.sh stress          # cancellation, resolutions, huge river, leak checks
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=$(mktemp -d)
javac --release 25 -d "$OUT" $(find src/main/java/ax/ax/river -name '*.java') devtools/Harness.java devtools/Stress.java
if [ "${1:-}" = "stress" ]; then java -Xmx1500m -cp "$OUT" Stress; else java -Xmx2g -cp "$OUT" Harness "$@"; fi
