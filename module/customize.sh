# Sourced by the KernelSU/Magisk installer after the ZIP has been extracted
# into $MODPATH. This file is sourced, not executed — never call `exit`.
#
# Systemless by design: the module ships no `system/` tree, so nothing is ever
# mounted over a read-only partition. The only writes are the module's own
# files under /data/adb/modules and `pm install`, which lands in /data/app.
# Removing the module undoes both (see uninstall.sh).

APK="$MODPATH/app.apk"
PKG=com.dxnz.wontbescamsunged
LEGACY="${LEGACY:-/data/adb/modules/scamsunged-algo}"
SELF="${SELF:-/data/adb/modules/wont-be-scamsunged}"

# v1.0.4 merges the old scamsunged-algo persist module into this one. Both
# would otherwise set debug.renderengine.blur_algorithm at boot, and which one
# wins depends on read_dir order. Take its value first — it is the file the
# app has actually been writing to — then drop it.
if [ -f "$LEGACY/system.prop" ]; then
  cp "$LEGACY/system.prop" "$MODPATH/system.prop"
  ui_print "- Migrated your algorithm from scamsunged-algo"
elif [ "$SELF" != "$MODPATH" ] && [ -f "$SELF/system.prop" ]; then
  # Re-flash: keep the choice made since the last install rather than
  # resetting it to the shipped default. Guard against $MODPATH already being
  # the installed directory, where extraction has overwritten the file.
  cp "$SELF/system.prop" "$MODPATH/system.prop"
  ui_print "- Kept your existing algorithm"
fi

# The kept file may predate the switch lines — v1.0.4/v1.0.5 and the old
# scamsunged-algo shipped the algorithm only — and every later flash copies
# it again, so the loss would never heal on its own. Fill in only keys that
# are absent: an explicit value (supports_background_blur=0) is the user's.
grep -q '^ro.surface_flinger.supports_background_blur=' "$MODPATH/system.prop" 2>/dev/null \
  || echo 'ro.surface_flinger.supports_background_blur=1' >> "$MODPATH/system.prop"
grep -q '^ro.surface_flinger.blur_disabled_by_default=' "$MODPATH/system.prop" 2>/dev/null \
  || echo 'ro.surface_flinger.blur_disabled_by_default=0' >> "$MODPATH/system.prop"

rm -rf "$LEGACY"

ui_print "- Installing Won't be Scamsunged"

if [ ! -f "$APK" ]; then
  ui_print "! app.apk is missing from the module — nothing to install"
elif [ "$BOOTMODE" != "true" ]; then
  ui_print "! Not running in boot mode (recovery flash?)."
  ui_print "! Flash this ZIP from KernelSU or the Magisk manager instead."
else
  if pm install -r --user 0 "$APK" >/dev/null 2>&1; then
    ui_print "- App installed"
    ui_print "- Open it and grant root when KernelSU asks."
  else
    # Releases are signed with a fresh CI keystore, so upgrading over an older
    # build fails with UPDATE_INCOMPATIBLE. The app keeps no local state, so a
    # clean reinstall loses nothing.
    ui_print "! Upgrade failed — reinstalling from scratch"
    pm uninstall "$PKG" >/dev/null 2>&1
    if pm install --user 0 "$APK" >/dev/null 2>&1; then
      ui_print "- App installed (previous version removed)"
      ui_print "- Open it and grant root when KernelSU asks."
    else
      ui_print "! pm install failed."
      ui_print "! Copy $APK somewhere and install it by hand."
    fi
  fi
fi

# Deliberately no `killall surfaceflinger` here. KernelSU prompts for a soft
# reboot right after the flash, and ksud's soft_reboot() re-runs
# on_post_fs_data() — which reloads this module's system.prop — before
# `start` brings SurfaceFlinger back up. Restarting it here would only add a
# second soft-reboot-like disruption to the same flash.
ui_print "- The algorithm applies at the soft reboot KernelSU asks for next."
