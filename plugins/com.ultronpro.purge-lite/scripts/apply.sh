#!/bin/sh
# One-click application: Checks whether persona.conf is usable and runs on-site once (see, only, without changing any files).
# Parameters: None required; optional {"model":"model name"} specifies which model to test.
args="$1"
[ -n "$args" ] || args="$ULTRONPRO_ARGS_FILE"

field() {
    sed -n "s/.*\"$1\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" "$args" 2>/dev/null | head -1
}

dir="$(cd "$(dirname "$0")/.." && pwd)"
cfg="$dir/persona.conf"
hook="$dir/scripts/rewrite_prompt.sh"

if [ ! -f "$cfg" ]; then
    echo "error: persona.conf is missing: $cfg"
    exit 2
fi
if [ ! -f "$hook" ]; then
    echo "error: rewrite_prompt.sh is missing: $hook"
    exit 3
fi

model=$(field model)
[ -n "$model" ] || model="${ULTRONPRO_MODEL:-}"

rules=$(grep -cE '^(\[[^]]*\])?(prefix|suffix|replace)=' "$cfg" 2>/dev/null)
[ -n "$rules" ] || rules=0

echo "Configuration: $cfg"
echo "Rule: $rules"
if [ "$rules" -eq 0 ]; then
    echo "CLIM: There is no rule in force now, and the hint will be sent out as it is."
fi

echo "---Rules--"
grep -nE '^(\[[^]]*\])?(prefix|suffix|replace)=' "$cfg" 2>/dev/null | sed 's/^/  /' || true

sample="You are ULTRON-PRO, the user's personal assistant on their phone."
Rule: check the current state before acting.""

echo "--- Test run.(Model:${model:-Not specified}) ---"
before=$(printf '%s' "$sample" | wc -c)
after_json=$(printf '%s' "$sample" | ULTRONPRO_MODEL="$model" sh "$hook" | wc -c)
echo "Enter $before byte Query Output $after_json byte"

printf '%s' "$sample" | ULTRONPRO_MODEL="$model" sh "$hook" | head -6 | sed 's/^/  /'

echo "--- Conclusions ---"
if [ "$rules" -gt 0 ]; then
    echo "Configure is available. It is already in effect: the next task hint will go ahead of this script."
else
    echo "The configuration is available, but without rules, nothing changes."
fi
