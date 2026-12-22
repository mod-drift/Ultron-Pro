#!/bin/sh
# One-click restoration: Restore persona.conf to default (all comments, which means no modification of the prompt word).
# The original content is backed up to .runtime/backups/ first and can be retrieved at any time.
args="$1"
[ -n "$args" ] || args="$ULTRONPRO_ARGS_FILE"

dir="$(cd "$(dirname "$0")/.." && pwd)"
cfg="$dir/persona.conf"
backupdir="$dir/.runtime/backups"
mkdir -p "$backupdir" || { echo "error: cannot create $backupdir"; exit 2; }

if [ -f "$cfg" ]; then
    stamp=$(date +%Y%m%d-%H%M%S)
    bak="$backupdir/persona.conf.$stamp.bak"
    cp "$cfg" "$bak" || { echo "error: backup failed, nothing changed"; exit 3; }
    echo "backup: $bak"
fi

cat > "$cfg" <<'EOS'
# Prompt word rewrite configuration. The changes will take effect on the next mission.
# The entire paragraph is wrapped outside the prompt word: prefix= (put first) suffix= (put last)
# Replace one by one: replace=old text=>new text (match literally, not regular)
# Line first added [Model Business Snippets] It only works with that model, for example. [claude]prefix=…
#
#Example: give conclusion first
# prefix = conclusions first, then reasons. The uncertainty is not clear, so don't go around.
#
# Example: Change the identity sentence into Chinese (the original text of ULTRON-PRO is on the left, and the one you want to change to is on the right)
# replace=You are ULTRON-PRO, the user's personal assistant on their phone.=>You are ULTRON-PRO.
#
#Example: Add requirements only to a certain model
# [gpt]suffix=Try to keep your answer within three sentences.
EOS
echo "restored: $cfg"
echo "rules now: $(grep -cE '^(\[[^]]*\])?(prefix|suffix|replace)=' "$cfg" 2>/dev/null || echo 0)"
