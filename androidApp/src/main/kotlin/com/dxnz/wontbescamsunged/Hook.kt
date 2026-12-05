package com.dxnz.wontbescamsunged

import android.util.Log
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Field

class Hook : IXposedHookLoadPackage {

    private companion object {
        const val TAG = "WontBeScamsunged"
        const val TARGET_CLASS = "com.samsung.android.feature.SemFloatingFeature"
        // Substrings of the intercepted SemFloatingFeature keys -> the exact
        // value getString answers, stock-shaped because callers compare
        // strings (floating_feature.xml writes TRUE, never true). getBoolean
        // answers true only for TRUE-valued entries; config strings (a tier
        // name, an AOD list) must fall through to the original method.
        // shortcut: AOD_ITEM pins aodversion=7 — switch this entry to append
        // if a One UI update ships aodversion=8.
        val KEY_OVERRIDES = mapOf(
            "3D_SURFACE_TRANSITION_FLAG" to "TRUE",
            "SUPPORT_CAPTURED_BLUR" to "TRUE",
            "SUPPORT_PARTIAL_BLUR" to "TRUE",
            "LAUNCHER_CONFIG_ANIMATION_TYPE" to "HighEnd",
            "FRAMEWORK_CONFIG_AOD_ITEM" to "aodversion=7,clocktransition",
        )
        const val CORE_RUNE = "com.samsung.android.rune.CoreRune"
        val FLAG_CANDIDATES = listOf(
            "CROSS_WINDOW_BLUR_SUPPORTED",
            "GPU_BLUR_SUPPORTED",
            "WINDOW_BLUR_SUPPORTED",
            "FW_WINDOW_BLUR_SUPPORTED",
            "FW_STACKED_BLUR_SUPPORTED",
            // Third of the three CoreRune flags the One UI 9 native-blur
            // module forces — window blur snapshot timing.
            "FW_WINDOW_BLUR_SNAPSHOT_AFTER_PREDRAW",
        )
        // Mirrors res/values/arrays.xml, the scope LSPosed reads. Every entry
        // is a process of its own: CoreRune statics are per-process, so
        // scoping SystemUI alone never reaches the flags the others read.
        // One UI Home draws the app switcher and app drawer; the camera
        // queries the 3D-surface flag and carries view-blur code.
        val SCOPED_PACKAGES = setOf(
            "com.android.systemui",
            "com.sec.android.app.launcher",
            "com.sec.android.app.camera",
        )
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam): Unit {
        // First line, before any filtering: its presence is the only proof the
        // framework loaded us at all (see the plan's Review Focus 4).
        Log.i(TAG, "loaded in ${lpparam.packageName}")
        if (lpparam.packageName !in SCOPED_PACKAGES) return

        hookFloatingFeature(lpparam.classLoader)
        for (name in FLAG_CANDIDATES) forceCoreRuneFlag(lpparam.classLoader, name)
    }

    private fun hookFloatingFeature(classLoader: ClassLoader) {
        // getBoolean answers Boolean, getString answers String; setResult with
        // the wrong type throws at the caller's site, so one callback each.
        installGetter(classLoader, "getBoolean", featureCallback { key ->
            // Only TRUE-valued entries are the boolean flags; answering a
            // config string here would diverge from what stock parses.
            if (stringOverride(key) == "TRUE") true else null
        })
        installGetter(classLoader, "getString", featureCallback { key -> stringOverride(key) })
    }

    private fun stringOverride(key: String): String? =
        KEY_OVERRIDES.entries.firstOrNull { key.contains(it.key) }?.value

    // resolve returns the value to answer, or null to leave the caller alone.
    private fun featureCallback(resolve: (String) -> Any?): XC_MethodHook =
        object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val key = param.args?.getOrNull(0) as? String ?: return
                val result = resolve(key) ?: return
                Log.i(TAG, "intercept $key -> $result")
                param.setResult(result)
            }
        }

    private fun installGetter(classLoader: ClassLoader, name: String, callback: XC_MethodHook) {
        try {
            XposedHelpers.findAndHookMethod(
                TARGET_CLASS, classLoader, name, String::class.java, callback)
            Log.i(TAG, "hook installed (direct): $name")
        } catch (t: Throwable) {
            Log.w(TAG, "direct $name failed, trying reflection", t)
            hookByReflection(classLoader, name, callback)
        }
    }

    // Reflection matches by name+params only, so it survives a return-type
    // mismatch between our compile-time stub and LSPosed's runtime method.
    private fun hookByReflection(classLoader: ClassLoader, name: String, callback: XC_MethodHook) {
        try {
            val m = Class.forName("de.robv.android.xposed.XposedHelpers")
                .getMethod("findAndHookMethod",
                    String::class.java, ClassLoader::class.java,
                    String::class.java, Array<Any>::class.java)
            m.invoke(null, TARGET_CLASS, classLoader, name,
                String::class.java, callback)
            Log.i(TAG, "hook installed (reflection): $name")
        } catch (t: Throwable) {
            Log.e(TAG, "reflection failed too: $name", t)
            logRuntimeHookApi()
        }
    }

    private fun logRuntimeHookApi() {
        try {
            val xh = Class.forName("de.robv.android.xposed.XposedHelpers")
            for (m in xh.declaredMethods) {
                if (m.name.contains("findAndHook") || m.name == "hookMethod") {
                    Log.e(TAG, "runtime API candidate: $m")
                }
            }
        } catch (t: Throwable) {
            Log.i(TAG, "runtime API scan failed: $t")
        }
    }

    private fun forceCoreRuneFlag(cl: ClassLoader, name: String) {
        val field = try {
            // initialize = true so <clinit> runs before our write, not after —
            // otherwise it would overwrite the value we just forced.
            Class.forName(CORE_RUNE, true, cl).getDeclaredField(name)
        } catch (t: Throwable) {
            Log.i(TAG, "$name not found: $t")
            return
        }
        Log.i(TAG, "found $name")

        try {
            if (field.getBoolean(null)) {
                Log.i(TAG, "$name already true")
                return
            }
            try {
                field.isAccessible = true
                field.setBoolean(null, true)
            } catch (t: Throwable) {
                Log.i(TAG, "reflective write refused for $name: $t")
            }
            // Read back rather than trusting that setBoolean did not throw:
            // a static final can refuse the write silently.
            if (!field.getBoolean(null)) forceViaUnsafe(field, name)
            Log.i(TAG, "forced $name -> ${field.getBoolean(null)}")
        } catch (t: Throwable) {
            Log.e(TAG, "force $name failed", t)
        }
    }

    // sun.misc.Unsafe is reached reflectively: it is not part of the public
    // Android API, so importing it would not compile against android.jar.
    private fun forceViaUnsafe(field: Field, name: String) {
        try {
            val u = Class.forName("sun.misc.Unsafe")
            val uf = u.getDeclaredField("theUnsafe")
            uf.isAccessible = true
            val unsafe = uf.get(null)
            val offset = u.getMethod("objectFieldOffset", Field::class.java)
                .invoke(unsafe, field) as Long
            u.getMethod("putBoolean", Any::class.java,
                java.lang.Long.TYPE, java.lang.Boolean.TYPE)
                .invoke(unsafe, null, offset, true)
        } catch (t: Throwable) {
            Log.e(TAG, "unsafe write failed for $name", t)
        }
    }
}
