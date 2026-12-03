# Sourced by the KernelSU/Magisk installer after the ZIP has been extracted
# into $MODPATH. This file is sourced, not executed — never call `exit`.
#
# Systemless by design: the module ships no `system/` tree, so nothing is ever
# mounted over a read-only partition. The only writes are the module's own
# files under /data/adb/modules and `pm install`, which lands in /data/app.
# Removing the module undoes both (see uninstall.sh).

ui_print "- Installing Won't be Scamsunged"

APK="$MODPATH/app.apk"
PKG=com.dxnz.wontbescamsunged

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
