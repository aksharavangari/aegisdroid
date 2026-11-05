#!/bin/bash
# AegisDroid Run Script
# Runs the AegisDroid CLI.

set -e

PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"

# Activate virtual environment
source "$PROJECT_DIR/.venv/bin/activate"

# Run the CLI
exec "$PROJECT_DIR/.venv/bin/python" -m aegisdroid.main "$@"
