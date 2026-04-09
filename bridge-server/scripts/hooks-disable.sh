#!/bin/bash
# Disable Claude Code hooks for Bridge Server
# Usage: ./hooks-disable.sh

SETTINGS_FILE="$HOME/.claude/settings.json"

if [ ! -f "$SETTINGS_FILE" ]; then
  echo "Error: $SETTINGS_FILE not found"
  exit 1
fi

node -e "
const fs = require('fs');
const settings = JSON.parse(fs.readFileSync('$SETTINGS_FILE', 'utf-8'));
delete settings.hooks;
fs.writeFileSync('$SETTINGS_FILE', JSON.stringify(settings, null, 2) + '\n');
console.log('Hooks removed from', '$SETTINGS_FILE');
"

echo "Done! Hooks disabled."
