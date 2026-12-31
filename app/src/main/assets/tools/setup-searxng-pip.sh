#!/usr/bin/env bash
# AndroidHarness built-in SearXNG setup (pip + virtualenv, NO Docker required)
set -euo pipefail

SEARX_ROOT="${SEARX_ROOT:-$HOME/.androidharness/searxng}"
SEARX_VENV="$HOME/.androidharness/searxng-venv"
SEARX_SETTINGS="$SEARX_ROOT/settings.yml"
SEARX_HOST="127.0.0.1"
SEARX_PORT="8888"

echo "[1/5] Preparing Python venv at $SEARX_VENV..."
mkdir -p "$SEARX_ROOT"
if [ ! -d "$SEARX_VENV" ]; then
  python3 -m venv "$SEARX_VENV"
fi
source "$SEARX_VENV/bin/activate"

echo "[2/5] Installing build helpers and SearXNG source via pip (no Docker)..."
pip install --upgrade pip setuptools wheel
pip install --upgrade pyyaml msgspec typing-extensions pybind11

if [ ! -d "$SEARX_ROOT/searxng-src" ]; then
  git clone --depth 1 https://github.com/searxng/searxng "$SEARX_ROOT/searxng-src"
fi
pip install --use-pep517 --no-build-isolation -e "$SEARX_ROOT/searxng-src"

echo "[3/5] Writing settings.yml with JSON API enabled for AndroidHarness..."
SECRET_KEY="$(python3 -c 'import secrets; print(secrets.token_hex(32))')"
cat > "$SEARX_SETTINGS" <<EOF
use_default_settings: true
general:
  instance_name: "AndroidHarness SearXNG"
  enable_metrics: false
search:
  safe_search: 1
  formats:
    - html
    - json
server:
  port: $SEARX_PORT
  bind_address: "$SEARX_HOST"
  secret_key: "$SECRET_KEY"
  limiter: false
  image_proxy: false
EOF

echo "[4/5] Verifying SearXNG import..."
SEARXNG_SETTINGS_PATH="$SEARX_SETTINGS" python3 -c "import searx.webapp; print('SearXNG ready')"

echo "[5/5] Starting SearXNG on http://$SEARX_HOST:$SEARX_PORT..."
export SEARXNG_SETTINGS_PATH="$SEARX_SETTINGS"
exec python3 -m searx.webapp
