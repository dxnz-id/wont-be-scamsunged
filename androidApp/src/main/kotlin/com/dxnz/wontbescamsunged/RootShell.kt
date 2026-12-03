package com.dxnz.wontbescamsunged

import android.content.Context
import java.io.File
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
    val sfPid: String,
    val persist: Boolean,
    val rootOk: Boolean,
)

object BlurRepo {

    const val PROP = "debug.renderengine.blur_algorithm"
    const val MODULE_DIR = "/data/adb/modules/scamsunged-algo"

    fun load(): BlurStatus {
        val prop = RootShell.getprop(PROP)
        val log = RootShell.su("logcat -d -b all -s RenderEngine")
        val pid = RootShell.su("pidof surfaceflinger")
        val persist = RootShell.su("test -d $MODULE_DIR && echo YES")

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
        return BlurStatus(
            prop = prop,
            active = active,
            activeLabel = when (active) {
                "gaussian" -> "Gaussian"
                "kawase2" -> "Kawase2 (dual-filtering)"
                "kawase" -> "Kawase (legacy)"
                else -> "unknown"
            },
            sfPid = pid.out.trim(),
            persist = persist.out.contains("YES"),
            rootOk = log.ok || pid.ok || persist.ok,
        )
    }

    /** setprop + restart SurfaceFlinger. Returns false if setprop failed. */
    fun apply(algo: String): Boolean {
        if (!RootShell.su("setprop $PROP $algo").ok) return false
        RootShell.su("killall surfaceflinger")
        return true
    }

    /** Install KernelSU module whose system.prop pins the chosen algorithm. */
    fun writePersist(context: Context, algo: String): Boolean {
        val cache = context.cacheDir
        val mod = File(cache, "sc_module.prop").apply {
            writeText(
                "id=scamsunged-algo\n" +
                    "name=Scamsunged Blur Algorithm\n" +
                    "version=1.0\n" +
                    "versionCode=1\n" +
                    "author=dxnz\n" +
                    "description=Persist $PROP across reboots\n"
            )
        }
        val sys = File(cache, "sc_system.prop").apply {
            writeText("$PROP=$algo\n")
        }
        val a = RootShell.su("mkdir -p $MODULE_DIR")
        val b = RootShell.su("cp ${mod.absolutePath} $MODULE_DIR/module.prop")
        val c = RootShell.su("cp ${sys.absolutePath} $MODULE_DIR/system.prop")
        return a.ok && b.ok && c.ok
    }

    fun clearPersist(): Boolean = RootShell.su("rm -rf $MODULE_DIR").ok
}
