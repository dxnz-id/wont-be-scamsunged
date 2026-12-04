package com.dxnz.wontbescamsunged

import java.util.concurrent.TimeUnit

object RootShell {

    class Result(val code: Int, val out: String) {
        val ok: Boolean get() = code == 0
    }

    /** Blocking — call from Dispatchers.IO only. */
    fun su(command: String, timeoutSec: Long = 30): Result {
        return try {
            val p = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val sb = StringBuilder()
            val reader = Thread {
                try {
                    p.inputStream.bufferedReader().forEachLine {
                        sb.append(it).append('\n')
                    }
                } catch (e: Exception) {
                    // stream closed underneath us; partial output is fine
                }
            }
            reader.start()
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                reader.join(1000)
                return Result(-1, "timeout")
            }
            reader.join(2000)
            Result(p.exitValue(), sb.toString().trim())
        } catch (e: Exception) {
            Result(-1, e.toString())
        }
    }

    /** Read a system property without root. */
    fun getprop(name: String): String {
        return try {
            val p = ProcessBuilder("getprop", name).start()
            p.inputStream.bufferedReader().readText().trim()
        } catch (e: Exception) {
            ""
        }
    }
}

data class BlurStatus(
    val prop: String,
    val active: String?,
    val activeLabel: String,
    /** Value pinned in the module's system.prop — what applies at the next boot. */
    val boot: String,
    /** Whether SurfaceFlinger renders blur at all; null = prop unset or unreadable. */
    val blurOn: Boolean?,
    val sfPid: String,
    val rootOk: Boolean,
)

object BlurRepo {

    const val PROP = "debug.renderengine.blur_algorithm"
    const val MODULE_DIR = "/data/adb/modules/wont-be-scamsunged"

    fun load(): BlurStatus {
        val prop = RootShell.getprop(PROP)
        val log = RootShell.su("logcat -d -b all -s RenderEngine")
        val pid = RootShell.su("pidof surfaceflinger")
        val file = RootShell.su("cat $MODULE_DIR/system.prop 2>/dev/null")

        // Last "Background Blurs Enabled (...)" line = algorithm chosen at SF init.
        val line = log.out.lineSequence()
            .lastOrNull { it.contains("Background Blurs Enabled") }
        val active = when {
            line == null -> null
            line.contains("Gaussian") -> "gaussian"
            line.contains("dual") -> "kawase2"
            line.contains("Kawase") -> "kawase"
            else -> null
        }
        val boot = file.out.lineSequence()
            .firstOrNull { it.startsWith("$PROP=") }
            ?.substringAfter('=')
            ?: ""
        // "" (unset or unreadable) stays null: unknown must not read as "off".
        val blurOn = RootShell.getprop("ro.surface_flinger.supports_background_blur")
            .let { if (it.isEmpty()) null else it == "1" }
        return BlurStatus(
            prop = prop,
            active = active,
            activeLabel = when (active) {
                "gaussian" -> "Gaussian"
                "kawase2" -> "Kawase2 (dual-filtering)"
                "kawase" -> "Kawase (legacy)"
                else -> "unknown"
            },
            boot = boot,
            blurOn = blurOn,
            sfPid = pid.out.trim(),
            rootOk = log.ok || pid.ok || file.ok,
        )
    }

    /** setprop + restart SurfaceFlinger. Returns false if setprop failed. */
    fun apply(algo: String): Boolean {
        if (!RootShell.su("setprop $PROP $algo").ok) return false
        RootShell.su("killall surfaceflinger")
        return true
    }

    /**
     * Kill SystemUI and the launcher so the LSPosed hook is applied on their
     * next start, without a reboot. Matches exact /proc cmdlines rather than
     * using killall or pkill -f: killall compares against comm, which Android
     * truncates to 15 characters so these names never match, and pkill -f would
     * also match the shell running this very command. Success is judged on
     * SystemUI alone — the launcher kill is best-effort in the same pass, since
     * a launcher that is not running needs no restart — so "root denied" and
     * "not found" are still not reported as success.
     */
    fun restartHookedProcesses(): Boolean =
        RootShell.su(
            "k=0; for p in /proc/[0-9]*; do " +
                "c=\$(cat \$p/cmdline 2>/dev/null); " +
                "[ \"\$c\" = com.android.systemui ] && { kill -9 \${p##*/} && k=1; }; " +
                "[ \"\$c\" = com.sec.android.app.launcher ] && kill -9 \${p##*/}; " +
                "done; [ \$k = 1 ]"
        ).ok

    /**
     * ro.* rejects setprop, so this needs resetprop. Returns false when it is
     * unreachable — the module's system.prop still fixes it at the next boot.
     */
    fun ensureBlurSwitch(): Boolean =
        RootShell.su(
            "resetprop ro.surface_flinger.supports_background_blur 1 && " +
                "resetprop ro.surface_flinger.blur_disabled_by_default 0"
        ).ok

    /**
     * Pin the algorithm for the next boot by rewriting only that line in this
     * module's own system.prop. The file also carries the blur-on lines, so
     * overwriting it wholesale would drop them and blur could come back off at
     * the next boot. Merged into the app module in v1.0.4: a second module
     * setting the same key would race it at boot, and which one wins depends
     * on read_dir order. Fails if the line or the file is missing rather than
     * silently creating a file that holds nothing but the algorithm.
     */
    fun writePersist(algo: String): Boolean =
        RootShell.su("sed -i 's/^$PROP=.*/$PROP=$algo/' $MODULE_DIR/system.prop && grep -q '^$PROP=' $MODULE_DIR/system.prop").ok
}
