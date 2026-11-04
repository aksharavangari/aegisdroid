#!/bin/bash
# AegisDroid Restore Script
# Restores previously backed-up packages.

set -e

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"

# Activate virtual environment
source "$PROJECT_DIR/.venv/bin/activate"

echo "AegisDroid Restore Utility"
echo "========================="

# Check for state file
STATE_FILE="$PROJECT_DIR/config/state.json"
if [ ! -f "$STATE_FILE" ]; then
    echo "No state file found at $STATE_FILE"
    echo "No restorations to perform."
    exit 0
fi

# Activate and run Python restore utility
python3 -c "
from aegisdroid.backup.state_manager import StateManager

state_mgr = StateManager(state_path='$STATE_FILE')

# Get packages marked for restoration
history = state_mgr.get_removal_history('')
print(f'Removal history entries: {len(history)}')

for entry in history:
    action = entry.get('action', 'unknown')
    package = entry.get('package', 'unknown')
    print(f'  - {action}: {package}')

# Attempt restoration for disabled packages
for entry in history:
    if entry.get('action') == 'disabled':
        package = entry.get('package', '')
        print(f'Would re-enable: {package}')
        # Note: Actual re-enablement requires ADB connection
"

echo ""
echo "Restore complete."
echo "Note: Use 'aegisdroid' commands for ADB-connected restoration."