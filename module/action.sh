#!/system/bin/sh
# Action button: read-only status. Choosing an algorithm needs a choice and a
# confirmation, and stdin here is /dev/null, so this script can ask for
# neither — that lives in the app.

PROP=debug.renderengine.blur_algorithm
MOD=/data/adb/modules/wont-be-scamsunged

active=$(getprop "$PROP")

echo "Property        : $PROP"
echo "Active now      : ${active:-<unset>}"
echo "SurfaceFlinger  : $(pidof surfaceflinger || echo 'not running')"
if [ -f "$MOD/system.prop" ]; then
  # Only the algorithm — the file also carries the two blur-switch lines.
  alg=$(grep '^debug.renderengine.blur_algorithm=' "$MOD/system.prop" | cut -d= -f2-)
  echo "On next boot    : ${alg:-stock (no algorithm line)}"
else
  echo "On next boot    : stock (no system.prop)"
fi
echo
echo "Open Won't be Scamsunged to change the algorithm."
exit 0
