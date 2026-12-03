# Runs when KernelSU removes the module. The APK was installed by this module,
# so drop it too — otherwise removal leaves an orphan app behind.
#
# Executed rather than sourced, and possibly before the framework is fully up,
# so failure here must never break the module's removal: both `pm` calls are
# best-effort and every path involved is on /data. Nothing touches a partition.
pm uninstall com.dxnz.wontbescamsunged >/dev/null 2>&1
exit 0
