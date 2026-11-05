#!/bin/bash
# AegisDroid Installation Script
# Installs AegisDroid and sets up the Python environment.

set -e

echo "========================================="
echo "  AegisDroid Installation"
echo "========================================="

# Determine project directory
PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
echo "Project directory: $PROJECT_DIR"

# Check Python version
PYTHON_VERSION=$(python3 --version 2>&1 | awk '{print $2}')
echo "Python version: $PYTHON_VERSION"

# Create virtual environment if it doesn't exist
if [ ! -d "$PROJECT_DIR/.venv" ]; then
    echo "Creating Python virtual environment..."
    python3 -m venv "$PROJECT_DIR/.venv"
fi

# Activate virtual environment
echo "Activating virtual environment..."
# shellcheck source=/dev/null
source "$PROJECT_DIR/.venv/bin/activate"

# Install dependencies
echo "Installing dependencies..."
pip install --upgrade pip
pip install rich typer pydantic pytest shellingham

# Install package in development mode
echo "Installing AegisDroid package..."
pip install -e "$PROJECT_DIR"

echo ""
echo "========================================="
echo "  AegisDroid installed successfully!"
echo "========================================="

echo ""
echo "Usage:"
echo "  aegisdroid check"
echo "  aegisdroid devices"
echo "  aegisdroid device-info"
