#!/bin/bash
# Enable Claude Code hooks for Bridge Server integration
# Usage: ./hooks-enable.sh

SETTINGS_FILE="$HOME/.claude/settings.json"
STATE_FILE="${BRIDGE_STATE_FILE:-$HOME/.claude-remote/bridge-state.json}"
HOOK_SECRET="${BRIDGE_HOOK_SECRET:-}"

if [ -z "$HOOK_SECRET" ] && [ -f "$STATE_FILE" ]; then
  HOOK_SECRET=$(node -e "
const fs = require('fs');
const path = '$STATE_FILE';
const state = JSON.parse(fs.readFileSync(path, 'utf-8'));
process.stdout.write(state.hookSecret || '');
")
fi

if [ -z "$HOOK_SECRET" ]; then
  echo "Error: hook secret not found."
  echo "Start the bridge server once, or set BRIDGE_HOOK_SECRET explicitly."
  exit 1
fi

PRE_TOOL_URL="http://localhost:3100/hooks/pre-tool-use?secret=$HOOK_SECRET"
POST_TOOL_URL="http://localhost:3100/hooks/post-tool-use?secret=$HOOK_SECRET"
STOP_URL="http://localhost:3100/hooks/stop?secret=$HOOK_SECRET"

if [ ! -f "$SETTINGS_FILE" ]; then
  echo "Error: $SETTINGS_FILE not found"
  exit 1
fi

# Backup current settings
cp "$SETTINGS_FILE" "$SETTINGS_FILE.bak.$(date +%s)"

# Add hooks using node (handles JSON properly)
node -e "
const fs = require('fs');
const settings = JSON.parse(fs.readFileSync('$SETTINGS_FILE', 'utf-8'));

settings.hooks = {
  PreToolUse: [
    {
      type: 'http',
      url: '$PRE_TOOL_URL',
      timeout: 300000
    }
  ],
  PostToolUse: [
    {
      type: 'http',
      url: '$POST_TOOL_URL',
      timeout: 3000
    }
  ],
  Stop: [
    {
      type: 'http',
      url: '$STOP_URL',
      timeout: 3000
    }
  ]
};

fs.writeFileSync('$SETTINGS_FILE', JSON.stringify(settings, null, 2) + '\n');
console.log('Hooks enabled in', '$SETTINGS_FILE');
console.log('Backup saved to', '$SETTINGS_FILE.bak.*');
"

echo ""
echo "Done! Hooks are now active for all Claude Code sessions."
echo "Make sure Bridge Server is running on port 3100."
echo "Hook secret loaded successfully."
echo "Run ./hooks-disable.sh to remove hooks."
