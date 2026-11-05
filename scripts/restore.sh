#!/bin/bash
# Re-enable one package previously disabled by AegisDroid.

set -e

PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
PYTHON="$PROJECT_DIR/.venv/bin/python"

if [ ! -x "$PYTHON" ]; then
    echo "AegisDroid environment not found. Run scripts/install.sh first." >&2
    exit 1
fi

exec "$PYTHON" -m aegisdroid.main restore "$@"
