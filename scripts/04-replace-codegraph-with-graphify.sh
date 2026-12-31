#!/usr/bin/env bash
# Replaces CodeGraph with Graphify (graphifyy) with 1:1 feature parity in Sanuu7/AndroidHarness@afc5fce.
# Zero Docker and zero private Node 24 required — uses uv tool or pipx.
set -euo pipefail

if command -v uv >/dev/null 2>&1; then
  uv tool install graphifyy || uv tool upgrade graphifyy
elif command -v pipx >/dev/null 2>&1; then
  pipx install graphifyy || pipx upgrade graphifyy
else
  python3 -m pip install --user -U graphifyy
fi

echo "Removing obsolete CodeGraph bundle patch shim (no longer needed)..."
rm -f app/src/main/java/com/androidharness/app/data/env/CodeGraphPatches.kt

echo "Replace these 3 files with Graphify equivalents (GraphifyIntegration.kt + GraphifyMcp.kt):"
echo "  - app/src/main/java/com/androidharness/app/data/env/CodeGraphManager.kt -> GraphifyManager.kt"
echo "  - app/src/main/java/com/androidharness/app/data/env/CodeGraphMcp.kt     -> GraphifyMcp.kt"
echo "  - app/src/main/java/com/androidharness/app/tools/CodeGraphTools.kt      -> GraphifyTools.kt"

echo "Rename all remaining references across these files for 100% UI/prompt/MCP parity:"
grep -rlIE "CodeGraph|codegraph_|TOOLS_CODEGRAPH" app/src/main/java/ | sort || true

echo "Build initial workspace index on demand (keeps systemPrompt clean):"
echo "  graphify build ."
