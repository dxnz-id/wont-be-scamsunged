package com.dxnz.wontbescamsunged

import android.graphics.ColorSpace
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.ColorSpaceProfiles
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import android.util.Size
import android.view.Surface
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import de.robv.android.xposed.XposedBridge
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
        // Blackmagic Camera gates its color space menu on Camera2 keys this
        // HAL never reports (the two profile maps) and on the COLOR_SPACE_PROFILES
        // capability bit. The maps get fabricated; the capability is appended
        // to the HAL's own list. Server-side validation reads the real
        // metadata, so both stay app-scoped.
        const val BLACKMAGIC_PACKAGE = "com.blackmagicdesign.android.blackmagiccam"
        const val COLOR_SPACE_PROFILES_KEY = "android.request.availableColorSpaceProfiles"
        const val DYNAMIC_RANGE_PROFILES_KEY = "android.request.availableDynamicRangeProfiles"
        const val CAPABILITIES_KEY = "android.request.availableCapabilities"
        const val COLOR_SPACE_PROFILES_CAPABILITY: Byte = 20
        // The menu gate above only opens the dialog; its entries come from
        // this lambda, which builds them from manager/a->l/n over the app's
        // own Room cache — that cache stores REC709 and nothing else, no
        // matter what the characteristics report. l/n are also read by the
        // session setup (core/a), so the lambda's returned ArrayList — the
        // menu's only input — is the one safe place to replace.
        const val MENU_LAMBDA_CLASS =
            "com.blackmagicdesign.android.settings.model.SettingsModel\$availableColorSpaces\$1"
        const val MENU_PROFILE_CLASS =
            "com.blackmagicdesign.android.utils.entity.ColorSpaceProfile"
        // Enum statics: w = Rec.709 (the default entry, kept selectable),
        // x = sRGB, y = P3 D65 (Display P3). Obfuscated field names, but
        // fixed for this app build; valueOf would pin the enum display
        // names instead ("Rec.709", "sRGB", "P3 D65").
        val MENU_PROFILE_FIELDS = listOf("w", "x", "y")
        // Selection guard: the menu's pick is persisted by
        // settings/model/h->F (selectColorSpace) through settings/f->p0
        // (setColorSpaceProfile); session setup writes Rec.709 again from
        // its cache right after a pick, and that second write is the
        // revert. p0 therefore drops Rec.709 unless h->F just ran with one
        // from the menu's handlers — ld6 and ss4 are the only non-session
        // callers of h->F (default package, obfuscated).
        // shortcut: all three names pin this app build; an update renames
        // them and the guard stops installing (each failure logged) —
        // re-derive from the dex after a Blackmagic update.
        const val SETTINGS_MODEL_CLASS = "com.blackmagicdesign.android.settings.model.h"
        const val SETTINGS_MANAGER_CLASS = "com.blackmagicdesign.android.settings.f"
        val SELECT_CALLERS = listOf("ld6", "ss4")
        // Session wiring: the pick lives in settings/f->q (a pl5 whose f
        // field is the StateFlow), and the settings/f instance is camera
        // model g->h. g->n2 runs at every session start before
        // createCaptureSession, so one capture there covers cold launch
        // (q is loaded from Room at app init) and same-session picks alike.
        // shortcut: these names pin this app build like the guard above —
        // re-derive from the dex after a Blackmagic update.
        const val CAMERA_MODEL_CLASS = "com.blackmagicdesign.android.camera.model.g"
        const val SESSION_START_METHOD = "n2"
        const val SETTINGS_INSTANCE_FIELD = "h"
        const val PICK_FLOW_FIELD = "q"
        const val FLOW_VALUE_FIELD = "f"
        const val SESSION_CAPTURE_CLASS = "android.hardware.camera2.impl.CameraDeviceImpl"
        // Recorded-file color tag: d94.run is the recorder's MediaFormat
        // builder (mime/color-format/color-standard/color-transfer/color-range);
        // color-transfer is the one key ColorUtils turns into both the MP4 colr
        // box and the H.264 VUI. shortcut: both names pin this app build —
        // re-derive from the dex after a Blackmagic update.
        const val ENCODER_FORMAT_CLASS = "d94"
        const val COLOR_TRANSFER_KEY = "color-transfer"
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
            BLACKMAGIC_PACKAGE,
        )
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam): Unit {
        // First line, before any filtering: its presence is the only proof the
        // framework loaded us at all (see the plan's Review Focus 4).
        Log.i(TAG, "loaded in ${lpparam.packageName}")
        if (lpparam.packageName !in SCOPED_PACKAGES) return

        // Blackmagic only needs the camera keys; the Samsung hooks must not
        // run in it (no SemFloatingFeature, no CoreRune there).
        if (lpparam.packageName == BLACKMAGIC_PACKAGE) {
            hookCameraCharacteristics()
            hookProfileAccessors()
            hookColorSpaceMenu(lpparam.classLoader)
            hookColorSpaceSelection(lpparam.classLoader)
            hookSessionColorSpace(lpparam.classLoader)
            hookEncoderColorTransfer(lpparam.classLoader)
            return
        }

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

    // No classLoader argument: the framework classes come from the boot
    // class loader. get() may be declared on CameraCharacteristics or
    // inherited from CameraMetadata depending on release, and Xposed
    // exact-match does not walk superclasses, so every get-shaped method
    // on both classes is hooked instead of guessing one signature.
    private fun hookCameraCharacteristics() {
        val callback = cameraKeyCallback()
        var hooked = 0
        for (cls in listOf(CameraCharacteristics::class.java, CameraMetadata::class.java)) {
            for (m in cls.declaredMethods) {
                if (m.name != "get" && m.name != "getOrDefault") continue
                if (m.parameterTypes.firstOrNull()?.name?.endsWith("Key") != true) continue
                try {
                    XposedBridge.hookMethod(m, callback)
                    hooked++
                    Log.i(TAG, "hook installed: ${cls.simpleName}.${m.name}")
                } catch (t: Throwable) {
                    Log.w(TAG, "hook refused: ${cls.simpleName}.${m.name}", t)
                }
            }
        }
        if (hooked == 0) {
            Log.e(TAG, "no Camera2 get() hooked; the color space menu stays closed")
            logRuntimeHookApi()
        }
    }

    // The boundary the get() hook cannot see: what the app's own logic
    // answers with, or asks of, the fabricated objects. Each call logs the
    // ORIGINAL result first — an empty one for a wrong format argument is
    // the root cause this instrumentation exists to expose — then answers
    // with the fixed set, so a format mismatch can no longer empty the menu.
    private fun hookProfileAccessors() {
        val callback = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val method = param.method as? java.lang.reflect.Method ?: return
                // Set<Named>, not ordinals: the signature is Set<Named>, and a
                // Set<Int> answer CCEs every caller back into the default menu.
                val answer: Any = when (method.name) {
                    "getSupportedColorSpaces" -> setOf(
                        ColorSpace.Named.SRGB,
                        ColorSpace.Named.DISPLAY_P3,
                    )
                    "getSupportedDynamicRangeProfiles", "getSupportedProfiles" ->
                        setOf(DynamicRangeProfiles.STANDARD)
                    else -> return
                }
                Log.i(TAG, "accessor ${method.name}(${param.args?.joinToString()}) " +
                    "original=${param.result ?: param.throwable ?: "null"} answering=$answer")
                param.setResult(answer)
            }
        }
        var hooked = 0
        val names = setOf(
            "getSupportedColorSpaces", "getSupportedDynamicRangeProfiles",
            "getSupportedProfiles",
        )
        for (cls in listOf(ColorSpaceProfiles::class.java, DynamicRangeProfiles::class.java)) {
            for (m in cls.declaredMethods) {
                if (m.name !in names) continue
                try {
                    XposedBridge.hookMethod(m, callback)
                    hooked++
                    Log.i(TAG, "hook installed: ${cls.simpleName}.${m.name}")
                } catch (t: Throwable) {
                    Log.w(TAG, "hook refused: ${cls.simpleName}.${m.name}", t)
                }
            }
        }
        if (hooked == 0) {
            Log.e(TAG, "no profile accessor hooked; the menu keeps the app's own answer")
        }
    }

    // The accessor answers never reach the menu: replace the lambda's own
    // answer wholesale. The downstream filter (encoder profile levels, codec
    // mime) is device-static and passes all three spaces, but it runs on the
    // cache's list — skipping it here also covers a cache miss, where the
    // lambda would otherwise return an empty list.
    private fun hookColorSpaceMenu(classLoader: ClassLoader) {
        try {
            // initialize = true so the enum's <clinit> has run before the
            // read — the constants do not exist until it has.
            val profile = Class.forName(MENU_PROFILE_CLASS, true, classLoader)
            val spaces = MENU_PROFILE_FIELDS.map { name ->
                val field = profile.getDeclaredField(name)
                field.isAccessible = true
                field.get(null)
            }
            XposedHelpers.findAndHookMethod(
                MENU_LAMBDA_CLASS, classLoader, "invokeSuspend", Any::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val original = param.result as? List<*> ?: return
                        Log.i(TAG, "menu color spaces $original -> $spaces")
                        // Same ArrayList shape the lambda itself builds: the
                        // caller may iterate or cast, and a Kotlin list
                        // implementation it does not expect CCEs at the menu.
                        param.setResult(ArrayList(spaces))
                    }
                })
            Log.i(TAG, "hook installed: availableColorSpaces -> $spaces")
        } catch (t: Throwable) {
            Log.e(TAG, "menu hook failed", t)
        }
    }

    // Set only when h->F runs with Rec.709 from a menu handler; every
    // p0 call clears it, so a grant never outlives the pick that made it.
    @Volatile
    private var allowRec709Write = false

    // Every color-space write funnels through p0, so one guard covers
    // the session's cache rewrite, the codec re-apply and any other auto
    // path. Blocking only Rec.709 leaves sRGB/P3 picks untouched and
    // keeps session setup (which reads l/n, not this) out of the way.
    private fun hookColorSpaceSelection(classLoader: ClassLoader) {
        val profile = try {
            // initialize = true so the enum <clinit> has run (see menu hook).
            Class.forName(MENU_PROFILE_CLASS, true, classLoader)
        } catch (t: Throwable) {
            Log.e(TAG, "selection guard: ColorSpaceProfile missing", t)
            return
        }
        val rec709 = try {
            profile.getDeclaredField("w").let {
                it.isAccessible = true
                it.get(null)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "selection guard: Rec.709 constant missing", t)
            return
        }
        try {
            XposedHelpers.findAndHookMethod(
                SETTINGS_MANAGER_CLASS, classLoader, "p0", profile,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val write = param.args?.getOrNull(0)
                        if (write !== rec709) {
                            allowRec709Write = false
                            return
                        }
                        if (allowRec709Write) {
                            allowRec709Write = false
                            Log.i(TAG, "Rec.709 write allowed (user pick)")
                            return
                        }
                        // Void method: a null result skips the original
                        // without tripping Xposed's non-null check.
                        Log.i(TAG, "blocked auto Rec.709 write (selection revert)")
                        param.setResult(null)
                    }
                })
            Log.i(TAG, "hook installed: write guard ${SETTINGS_MANAGER_CLASS}.p0")
        } catch (t: Throwable) {
            Log.e(TAG, "write guard failed", t)
        }
        try {
            XposedHelpers.findAndHookMethod(
                SETTINGS_MODEL_CLASS, classLoader, "F", profile,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val picked = param.args?.getOrNull(0)
                        // h->F is synchronous, so the menu handler's frame
                        // (ld6/ss4) is on the stack here; a session caller
                        // (core/a) is not a menu pick and gets no grant.
                        val caller = Thread.currentThread().stackTrace
                            .firstOrNull { it.className in SELECT_CALLERS }
                            ?.className
                        allowRec709Write = picked === rec709 && caller != null
                        Log.i(
                            TAG,
                            "selectColorSpace $picked allow=$allowRec709Write caller=$caller",
                        )
                    }
                })
            Log.i(TAG, "hook installed: pick flag ${SETTINGS_MODEL_CLASS}.F")
        } catch (t: Throwable) {
            Log.e(TAG, "pick flag failed", t)
        }
    }

    // Recorded-file color tag (investigation a). The recorder's transfer enum
    // has no sRGB member — VideoColorTransfer is DEFAULT/SDR_VIDEO/LINEAR/HLG/
    // ST2084, codes 0/3/1/7/6 — so a sRGB pick still writes color-transfer=3
    // (SMPTE170M), which ColorUtils turns into BOTH the MP4 colr box and the
    // H.264 VUI. Rewrite it to 2 (sRGB) only while the recorder's own format
    // builder is on the stack and only when the pick it read is sRGB; Rec.709
    // and P3 picks, plus every other setInteger caller, keep today's tag, so
    // a miss degrades to exactly the current behaviour (failure contract).
    //
    // d94.run configures the encoder ~500 ms BEFORE createCaptureSession
    // (dump-1627.log: raw.color.transfer at 16:30:40.206, `interpose pick=`
    // at 16:30:40.706), so pendingPick and RecordInterpose.mode are still
    // null at that point. The pick is therefore read from the recorder's own
    // stream config — d94.f (recorder.a, which extends uy) -> uy.a (oa6) ->
    // oa6.g (ArrayList of km7) -> [0] -> km7.o — the exact objects d94.run
    // itself reads before it chooses color-standard/color-transfer.
    // The output side runs on another thread, long after d94.run returned, so
    // the pick must outlive the builder: onOutputFormatChanged and
    // getOutputFormat both read it. Re-set on every d94.run, never cleared, so
    // it never outlives one encoder setup.
    @Volatile
    private var encoderPick: Any? = null

    // Non-null only while d94.run itself is on the stack (set in
    // beforeHookedMethod, cleared in afterHookedMethod). That is what keeps
    // the rewrite to 2 confined to the encoder's input format: the codec's
    // output format reaches setInteger too, and rewriting that one would put
    // the MP4 colr box back to ISO 13.
    private val encoderProfile = ThreadLocal<Any?>()

    // Callback classes already hooked: setCallback can be called more than
    // once per codec, and a second hook would relax and log the same format
    // twice. Only ever read from the setCallback hook itself.
    private val hookedOutputCallbacks = mutableSetOf<Class<*>>()

    private fun hookEncoderColorTransfer(classLoader: ClassLoader) {
        val srgb = try {
            // initialize = true so the enum <clinit> has run (see menu hook).
            Class.forName(MENU_PROFILE_CLASS, true, classLoader)
                .getDeclaredField("x").let { it.isAccessible = true; it.get(null) }
        } catch (t: Throwable) {
            Log.e(TAG, "encoder tag: sRGB constant missing", t)
            return
        }
        // shortcut: class + method name pinned to Blackmagic 3.5.1.0044.
        val run = try {
            Class.forName(ENCODER_FORMAT_CLASS, false, classLoader)
                .declaredMethods.firstOrNull { it.name == "run" && it.parameterTypes.isEmpty() }
        } catch (t: Throwable) {
            Log.e(TAG, "encoder tag: $ENCODER_FORMAT_CLASS missing", t)
            return
        }
        if (run == null) {
            Log.e(TAG, "encoder tag: $ENCODER_FORMAT_CLASS.run missing")
            return
        }
        try {
            XposedBridge.hookMethod(run, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val pick = profileOfEncoderConfig(param.thisObject)
                    encoderPick = pick
                    encoderProfile.set(pick)
                }
                // Xposed runs this on every exit, throw included; clear so a
                // later setInteger on any other MediaFormat — the codec's
                // output format included — never inherits the rewrite.
                override fun afterHookedMethod(param: MethodHookParam) {
                    encoderProfile.set(null)
                }
            })
            Log.i(TAG, "hook installed: encoder tag $ENCODER_FORMAT_CLASS.run")
        } catch (t: Throwable) {
            Log.e(TAG, "encoder tag hook failed", t)
            return
        }
        try {
            // Resolve the Method ourselves and hookMethod it: that is the
            // shape hookProfileAccessors already proves against the stub.
            val setInteger = MediaFormat::class.java.getDeclaredMethod(
                "setInteger", String::class.java, Int::class.javaPrimitiveType!!)
            XposedBridge.hookMethod(setInteger, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args?.getOrNull(0) != COLOR_TRANSFER_KEY) return
                    if (encoderPick !== srgb) return
                    if (encoderProfile.get() != null) {
                        // Encoder input: the VUI reads this, and 2 is the only
                        // value that makes it say sRGB.
                        Log.i(TAG, "encoder tag: color-transfer -> 2 (sRGB)")
                        param.args[1] = 2
                    } else {
                        // Everything the recorder writes once d94.run is off
                        // the stack — the codec output format and anything
                        // copied from it. Answer 0 (TransferUnspecified): AOSP
                        // maps TransferSRGB to ISO 13 and cannot emit ISO 10,
                        // so the colr box must not claim sRGB itself.
                        Log.i(TAG, "encoder tag: color-transfer -> 0 (${
                            Throwable().stackTrace.take(6).joinToString(" <- ") {
                                "${it.className.substringAfterLast('.')}.${it.methodName}"
                            }
                        })")
                        param.args[1] = 0
                    }
                }
            })
            Log.i(TAG, "hook installed: encoder tag MediaFormat.setInteger")
        } catch (t: Throwable) {
            Log.e(TAG, "encoder tag setInteger hook failed", t)
        }
        // The muxer's track format is the codec output format — only that one
        // carries csd-0 — and the app never calls MediaMuxer.addTrack (that
        // class appears in none of its dex files). Relax color-transfer on
        // both ways the app can receive that format, so the colr box records
        // unspecified instead of SMPTE2084 while the VUI, fixed at configure
        // time, keeps saying sRGB.
        try {
            val outputs = MediaCodec::class.java.declaredMethods
                .filter { it.name == "getOutputFormat" }
            outputs.forEach { m ->
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        relaxOutputFormat(param.result as? MediaFormat, srgb)
                    }
                })
            }
            val callbacks = MediaCodec::class.java.declaredMethods
                .filter { it.name == "setCallback" }
            callbacks.forEach { m ->
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        // Never throw into the app's setCallback: a broken
                        // hook here would have to fail closed, not fail the
                        // recording.
                        try {
                            val cb = param.args?.getOrNull(0) as? MediaCodec.Callback ?: return
                            if (!hookedOutputCallbacks.add(cb.javaClass)) return
                            val changed = cb.javaClass.methods.firstOrNull {
                                it.name == "onOutputFormatChanged" && it.parameterTypes.size == 2
                            }
                            if (changed == null) {
                                Log.w(TAG, "encoder tag: no onOutputFormatChanged on ${cb.javaClass.name}")
                                return
                            }
                            XposedBridge.hookMethod(changed, object : XC_MethodHook() {
                                override fun beforeHookedMethod(p: MethodHookParam) {
                                    relaxOutputFormat(p.args?.getOrNull(1) as? MediaFormat, srgb)
                                }
                            })
                            Log.i(TAG, "hook installed: encoder tag onOutputFormatChanged (${cb.javaClass.name})")
                        } catch (t: Throwable) {
                            Log.e(TAG, "encoder tag: callback hook failed", t)
                        }
                    }
                })
            }
            Log.i(TAG, "hook installed: encoder tag MediaCodec output (${outputs.size} getOutputFormat, ${callbacks.size} setCallback)")
        } catch (t: Throwable) {
            Log.e(TAG, "encoder tag output hook failed", t)
        }
    }

    // Output formats are copies the codec already consumed from, so this
    // cannot touch the encoder: the VUI was decided at configure time. A
    // failure here leaves today's wrong colr tag, never a bad recording.
    private fun relaxOutputFormat(format: MediaFormat?, srgb: Any?) {
        if (format == null || encoderPick !== srgb) return
        try {
            if (!format.containsKey(COLOR_TRANSFER_KEY)) return
            format.setInteger(COLOR_TRANSFER_KEY, 0)
        } catch (t: Throwable) {
            Log.w(TAG, "encoder tag: output format relax failed", t)
        }
    }

    // readField walks superclasses, so `.a` resolves on uy even though the
    // object is a recorder.a; index 0 is the stream d94.run itself takes.
    // Any failure returns null = no rewrite = today's tag.
    private fun profileOfEncoderConfig(target: Any?): Any? = try {
        val recorder = readField(target, "f")
        val streams = readField(readField(recorder, "a"), "g") as? List<*>
        streams?.getOrNull(0)?.let { readField(it, "o") }
    } catch (t: Throwable) {
        Log.w(TAG, "encoder tag: pick read failed: $t")
        null
    }

    // Pick captured at session start; null until the first n2 runs (or if
    // reflection failed) = leave the session unset = today's behavior.
    @Volatile
    private var pendingPick: Any? = null

    // The app's own session path never carries the menu pick (its profile
    // argument is a ColorSpaceTag when: Rec.709 / BT.2020-HLG only), which
    // is why createStream always logged colorSpace -1. So the pick is read
    // from settings/f->q at n2 (session start, before the session call) and
    // the interpose decision is taken per session. Approach A
    // (SessionConfiguration colorSpace write, which the serverside
    // converter proved not to convert pixels — and rejects BT709) is gone;
    // instead the record output surface is swapped for RecordInterpose's
    // own source surface which re-blits converted pixels onto the original
    // encoder surface. Rec.709/null/unknown picks stay on the direct path,
    // identical to today; every failure degrades to Rec.709 direct.
    private fun hookSessionColorSpace(classLoader: ClassLoader) {
        val profile = try {
            // initialize = true so the enum <clinit> has run (see menu hook).
            Class.forName(MENU_PROFILE_CLASS, true, classLoader)
        } catch (t: Throwable) {
            Log.e(TAG, "session color space: ColorSpaceProfile missing", t)
            return
        }
        fun constant(name: String): Any? = try {
            profile.getDeclaredField(name).let { it.isAccessible = true; it.get(null) }
        } catch (t: Throwable) {
            Log.e(TAG, "session color space: $name constant missing", t)
            null
        }
        val rec709 = constant("w")
        val srgb = constant("x")
        val p3 = constant("y")
        if (rec709 == null || srgb == null || p3 == null) return

        try {
            // Plain reflection: the compile-time Xposed stub exposes no
            // findClass/getObjectField/callMethod (see hookByReflection).
            val model = Class.forName(CAMERA_MODEL_CLASS, false, classLoader)
            val capture = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    pendingPick = try {
                        val settings = readField(param.thisObject, SETTINGS_INSTANCE_FIELD)
                        val holder = readField(settings, PICK_FLOW_FIELD)
                        val flow = readField(holder, FLOW_VALUE_FIELD)!!
                        flow.javaClass.getMethod("getValue").invoke(flow)
                    } catch (t: Throwable) {
                        Log.e(TAG, "pick capture failed", t)
                        null
                    }
                }
            }
            var hooked = 0
            for (m in model.declaredMethods) {
                if (m.name != SESSION_START_METHOD) continue
                XposedBridge.hookMethod(m, capture)
                hooked++
            }
            if (hooked == 0) {
                Log.e(TAG, "no $SESSION_START_METHOD; the pick is never captured")
            } else {
                Log.i(TAG, "hook installed: pick capture " +
                    "$CAMERA_MODEL_CLASS.$SESSION_START_METHOD ($hooked)")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "pick capture hook failed", t)
        }

        try {
            // Plain reflection: the compile-time Xposed stub exposes no
            // findClass (see hookByReflection); hookMethod matches by name
            // only, so the exact signature is not needed.
            // shortcut: hook point is createCaptureSession(SessionConfiguration)
            // because pick change does a full camera reopen (fresh.log 13:29:38
            // CameraService::connect) and no session-parameters setter exists
            // on this framework; single arg — StateCallback comes from
            // sc.mStateCallback (existing readFieldOrNull fallback).
            val cameraDevice = Class.forName(SESSION_CAPTURE_CLASS, false, classLoader)
            val interpose = object : XC_MethodHook() {
                // swap runs BEFORE the framework reads sc (output surfaces +
                // mStateCallback synchronously inside createCaptureSession);
                // after restores first on every path (design round-6).
                override fun beforeHookedMethod(param: MethodHookParam) = interposeBeforeSessionParameters(param, rec709, srgb, p3)
                override fun afterHookedMethod(param: MethodHookParam) = interposeAfterSessionParameters(param, rec709, srgb, p3)
            }
            var hooked = 0
            for (m in cameraDevice.declaredMethods) {
                // shortcut: pinned framework method name (see above).
                if (m.name != "createCaptureSession") continue
                // only the single-SessionConfiguration overload; the
                // List<Surface>/List<OutputConfiguration> overloads stay untouched.
                if (m.parameterTypes.size != 1 || m.parameterTypes[0] != SessionConfiguration::class.java) continue
                XposedBridge.hookMethod(m, interpose)
                hooked++
            }
            if (hooked == 0) {
                Log.e(TAG, "no createCaptureSession(SessionConfiguration); the record path is never interposed")
            } else {
                Log.i(TAG, "hook installed: session $SESSION_CAPTURE_CLASS.createCaptureSession ($hooked)")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "session interpose hook failed", t)
        }
    }

    // Before createCaptureSession (the app has handed the framework a fully
    // built SessionConfiguration; nothing read yet): swap the media-recorder
    // output surface for RecordInterpose's own source surface so the module
    // re-blits converted pixels onto the original encoder surface. The
    // framework reads SessionConfiguration's output surfaces AND
    // mStateCallback synchronously inside createCaptureSession, so the
    // mutation must happen here (beforeHookedMethod); interposeAfterSessionParameters
    // restores both before the app can observe them. Everything here is
    // best-effort: any doubt → log `interpose skip: <reason>`, restore, and
    // the session runs untouched = Rec.709 direct; in every failure case
    // return normally so the ORIGINAL method still runs (direct path).
    // Failure contract (hard): release + RecordInterpose.disabled = true +
    // `interpose skip: <reason>`; never a black/broken recording.
    // `interpose pick=<nama> size=<WxH>`, `interpose skip:`, `session output:`,
    // `uMode=0` identity are the log surface; guard log `blocked auto Rec.709 write` unchanged.
    private fun interposeBeforeSessionParameters(
        param: MethodHookParam,
        rec709: Any,
        srgb: Any,
        p3: Any,
    ) {
        // sticky kill switch FIRST: once set, always the direct path.
        if (RecordInterpose.disabled) return
        // no `param.throwable` check here: the original method has not run
        // yet; synchronous-framework-failure handling lives in
        // interposeAfterSessionParameters (nothing mutated yet at this point).
        val sc = param.args?.getOrNull(0) as? SessionConfiguration ?: return
        // capturedPick ?: return — no pick, no interposition.
        val pick = pendingPick ?: return
        // pick == "Rec.709" → no interposition, direct path (guard ordering
        // with the `blocked auto Rec.709 write` selection guard untouched);
        // drop any producer a previous interposed session left on the
        // encoder queue before this direct session (design §3a).
        if (isPick(pick, rec709, "Rec.709")) {
            RecordInterpose.releaseDirect()
            return
        }
        // uMode for the shader: 1 = sRGB, 2 = P3 (set before creating the
        // session); 0 identity unused here (Task 6). Unknown pick → direct.
        val mode = when {
            isPick(pick, srgb, "sRGB") -> 1
            isPick(pick, p3, "P3 D65") -> 2
            else -> {
                RecordInterpose.releaseDirect()
                return
            }
        }
        // original mStateCallback (arg1); async onConfigureFailed is wrapped.
        // shortcut: "mStateCallback" field pinned to Blackmagic 3.5.1.0044.
        val original = param.args?.getOrNull(1) as? CameraCaptureSession.StateCallback
            ?: readFieldOrNull(sc, "mStateCallback") as? CameraCaptureSession.StateCallback
        if (original == null) {
            RecordInterpose.releaseDirect()
            return
        }

        // layered identification (design §failure contract):
        //   1. mOutputConfigurations → mSurfaces of each OutputConfiguration
        //   2. media-recorder-sized surface (match configured WxH) → candidate
        //   3. no match → `interpose skip: <reason>`, direct path (no disable)
        val selection = try {
            findRecordSurface(sc)
        } catch (t: Throwable) {
            // any throw on the identification path → degrade to Rec.709 direct;
            // nothing mutated yet — pass no restore args.
            disableAndRelease("identification failed: $t")
            return
        }
        val candidate = selection.first
        if (candidate == null) {
            logSkip(selection.second ?: "no media codec output")
            RecordInterpose.releaseDirect()
            return
        }

        val list = candidate.list
        val originalSurface = candidate.original
        // uMode set from the pick before creating the session.
        RecordInterpose.mode = mode
        // module-owned source surface replaces the app's record surface;
        // `gl not ready` → release + disable + restore + `interpose skip`.
        val src = try {
            RecordInterpose.createSource()
        } catch (t: Throwable) {
            // nothing mutated yet (createSource ran before any swap);
            // restore args are harmless no-ops — kept for the contract.
            disableAndRelease(
                "gl not ready",
                restoreList = list, restoreSurface = originalSurface, output = originalSurface,
            )
            return
        }
        var session: RecordInterpose.Session? = null
        // set once list[0] has been overwritten with src (restore required on any throw after)
        var listMutated = false
        // set once sc.mStateCallback has been overwritten with wrapped
        var callbackWrapped = false
        try {
            // size our source to the displaced output (match configured WxH);
            // sizing lives in RecordInterpose on the SurfaceTexture — Surface has no such method (proven on device).
            RecordInterpose.setSourceSize(candidate.width, candidate.height)
            // in-place swap (recorded original restored on every failure).
            list[0] = src
            listMutated = true
            // output = the original app/encoder surface displaced.
            val swapSession = RecordInterpose.createSession(src, originalSurface)
            session = swapSession
            val wrapped = wrapStateCallback(original, list, originalSurface, swapSession)
            // public SessionConfiguration API (design §2): wrap mStateCallback.
            // shortcut: "mStateCallback" is a final field set via constructor —
            // SessionConfiguration has no setStateCallback method (NoSuchMethodException
            // proven on device 19:48:50); we set it in beforeHookedMethod so
            // the framework reads the wrapped callback synchronously inside
            // createCaptureSession; interposeAfterSessionParameters restores
            // the original field before the app can observe it.
            XposedHelpers.setObjectField(sc, "mStateCallback", wrapped)
            callbackWrapped = true
            // single-arg overload has no args[1]; the mStateCallback write above is the real application.
            param.args?.let { if (it.size > 1) it[1] = wrapped }
            Log.i(TAG, "interpose pick=${pickName(pick, rec709, srgb, p3)} " +
                "size=${candidate.width}x${candidate.height}")
            // stash what the after-hook must restore; before/after hooks run
            // on the same caller thread. Set last: nothing may throw after.
            pendingSwap.set(Swap(list, originalSurface, sc, original))
        } catch (t: Throwable) {
            // any throw AFTER list[0] = src: restore original output +
            // original callback + clear slot BEFORE the existing failure
            // contract; any throw before the list mutation: no restore args.
            if (listMutated) {
                try {
                    list[0] = originalSurface
                } catch (rt: Throwable) {
                    Log.w(TAG, "interpose restore failed: $rt")
                }
                if (callbackWrapped) {
                    try {
                        XposedHelpers.setObjectField(sc, "mStateCallback", original)
                    } catch (rt: Throwable) {
                        Log.w(TAG, "interpose restore failed: $rt")
                    }
                }
                pendingSwap.set(null)
                // any throw: restore original output surface so direct path runs.
                disableAndRelease(
                    "swap failed: $t",
                    restoreList = list, restoreSurface = originalSurface,
                    session = session, source = src, output = originalSurface,
                )
            } else {
                disableAndRelease("swap failed: $t")
            }
        }
    }

    // After createCaptureSession returns: ALWAYS restore first — the app's
    // own objects are pristine again before anything else runs — then map a
    // synchronous framework throw; a live interposed session needs nothing
    // here (async onConfigureFailed is wrapped on mStateCallback, unchanged).
    private fun interposeAfterSessionParameters(
        param: MethodHookParam,
        rec709: Any,
        srgb: Any,
        p3: Any,
    ) {
        // before/after hooks run on the same caller thread; clear unconditionally.
        val swap = pendingSwap.get()
        pendingSwap.set(null)
        if (swap != null) {
            // restore original output + original callback whether or not the
            // original method threw; wrap in try/catch like disableAndRelease.
            try {
                swap.list[0] = swap.originalSurface
            } catch (t: Throwable) {
                Log.w(TAG, "interpose restore failed: $t")
            }
            try {
                XposedHelpers.setObjectField(swap.sc, "mStateCallback", swap.originalCallback)
            } catch (t: Throwable) {
                Log.w(TAG, "interpose restore failed: $t")
            }
        }
        // Synchronous framework throw: restore done above; revert + sticky
        // disable + release + log; original throwable propagates to app.
        // EVERY failure path degrades to Rec.709 direct; restore args are
        // unnecessary (already restored) but harmless — keep existing shape.
        if (param.throwable != null) {
            disableAndRelease("synchronous framework failure: ${param.throwable}")
            return
        }
        // otherwise the interposed session is live: framework configured
        // with our src; wrapped callback installed for async onConfigureFailed
        // → disableAndRelease path unchanged.
    }

    // What interposeBeforeSessionParameters stashed for interposeAfterSessionParameters
    // to restore; per-caller-thread (before/after hooks share it).
    private data class Swap(
        val list: MutableList<Surface>,
        val originalSurface: Surface,
        val sc: SessionConfiguration,
        val originalCallback: CameraCaptureSession.StateCallback,
    )

    private val pendingSwap = ThreadLocal<Swap?>()

    // original callback delegated unchanged; async onConfigureFailed triggers
    // the same disable + release + restore (design §failure contract). All
    // other callbacks pass straight through.
    private fun wrapStateCallback(
        original: CameraCaptureSession.StateCallback,
        restoreList: MutableList<Surface>,
        restoreSurface: Surface,
        session: RecordInterpose.Session,
    ): CameraCaptureSession.StateCallback = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(session: CameraCaptureSession) = original.onConfigured(session)

        // shortcut: "onConfigureFailed" pinned framework callback (Blackmagic 3.5.1.0044).
        override fun onConfigureFailed(session2: CameraCaptureSession) {
            disableAndRelease(
                "onConfigureFailed",
                restoreList = restoreList, restoreSurface = restoreSurface,
                session = session, source = session.source, output = session.output,
            )
            original.onConfigureFailed(session2)
        }

        override fun onReady(session: CameraCaptureSession) = original.onReady(session)
        override fun onActive(session: CameraCaptureSession) = original.onActive(session)
        override fun onCaptureQueueEmpty(session: CameraCaptureSession) = original.onCaptureQueueEmpty(session)
        override fun onClosed(session: CameraCaptureSession) = original.onClosed(session)
        override fun onSurfacePrepared(session: CameraCaptureSession, surface: Surface) =
            original.onSurfacePrepared(session, surface)
    }

    // sticky kill switch + restore original output + `interpose skip` + release.
    private fun disableAndRelease(
        reason: String,
        restoreList: MutableList<Surface>? = null,
        restoreSurface: Surface? = null,
        session: RecordInterpose.Session? = null,
        source: Surface? = null,
        output: Surface? = null,
    ) {
        try {
            if (restoreList != null && restoreSurface != null && restoreList.isNotEmpty()) {
                restoreList[0] = restoreSurface
            }
        } catch (t: Throwable) {
            Log.w(TAG, "interpose restore failed: $t")
        }
        RecordInterpose.disabled = true
        logSkip(reason)
        // release on every failure path; construct a session if none exists
        // (release still drops our EGL producer; dummy when no output known).
        val target = session ?: run {
            // no no-arg Surface constructor; Surface(SurfaceTexture) accepts null
            // → detached dummy target (only passed to RecordInterpose.release).
            val out = output ?: restoreSurface ?: Surface(null as SurfaceTexture?)
            RecordInterpose.Session(source ?: out, out)
        }
        try {
            RecordInterpose.release(target)
        } catch (t: Throwable) {
            Log.w(TAG, "interpose release failed: $t")
        }
    }

    private fun logSkip(reason: String) = Log.i(TAG, "interpose skip: $reason")

    // one output in a session + its mutable surface list + configured size.
    private class RecordCandidate(
        val list: MutableList<Surface>,
        val original: Surface,
        val width: Int,
        val height: Int,
        val surfaceType: Int,
    )

    // Layered record-output identification (design §Approaches). Returns
    // (candidate, null) or (null, reason); probes EVERY output in EVERY
    // session via RecordInterpose.probeLog (`session output: type=<t> size=<WxH>`).
    @Suppress("UNCHECKED_CAST")
    private fun findRecordSurface(sc: SessionConfiguration): Pair<RecordCandidate?, String?> {
        // shortcut: "mOutputConfigurations" field pinned to Blackmagic 3.5.1.0044.
        val raw = readFieldOrNull(sc, "mOutputConfigurations")
            // shortcut: "getOutputConfigurations" public API pinned to Blackmagic 3.5.1.0044.
            ?: sc.outputConfigurations
        val outputs = (raw as? List<*>)?.filterIsInstance<OutputConfiguration>().orEmpty()
        if (outputs.isEmpty()) return null to "no media codec output"

        val singles = ArrayList<RecordCandidate>()
        for (o in outputs) {
            // shortcut: "getConfiguredSize" pinned to Blackmagic 3.5.1.0044 framework.
            // hidden on the compile classpath (public android.jar) → reflection;
            // android.util.Size is public so width/height reads compile.
            val size = try { o.javaClass.getMethod("getConfiguredSize").invoke(o) as? Size } catch (t: Throwable) { null }
            val w = size?.width ?: 0
            val h = size?.height ?: 0
            // shortcut: "getSurfaceType" pinned to Blackmagic 3.5.1.0044 framework.
            // hidden on the compile classpath (public android.jar) → reflection.
            val type = try { o.javaClass.getMethod("getSurfaceType").invoke(o) as? Int ?: -1 } catch (t: Throwable) { -1 }
            // shortcut: "mSurfaces" ArrayList field pinned to Blackmagic 3.5.1.0044.
            val list = readFieldOrNull(o, "mSurfaces") as? MutableList<Surface>
            // probe every output in every session, forever (design §2.4).
            if (list != null) {
                for (s in list) if (s != null) try { RecordInterpose.probeLog(s, w, h) } catch (_: Throwable) {}
            } else {
                // shortcut: "getSurface" pinned to Blackmagic 3.5.1.0044 framework.
                val s = try { o.surface } catch (t: Throwable) { null }
                if (s != null) try { RecordInterpose.probeLog(s, w, h) } catch (_: Throwable) {}
            }
            // exactly one surface + known size → singles (multi-surface → too ambiguous).
            if (list != null && list.size == 1 && list[0] != null && w > 0 && h > 0) {
                singles += RecordCandidate(list, list[0], w, h, type)
            }
        }
        if (singles.isEmpty()) return null to "no media codec output"

        // layer 1: SURFACE_TYPE_MEDIA_CODEC + exactly one match → use.
        // shortcut: SURFACE_TYPE_MEDIA_CODEC pinned to Blackmagic 3.5.1.0044 framework.
        // hidden constant on the compile classpath (public android.jar) → reflection;
        // read failure → null → no match → existing skip path below.
        val mediaCodecType = try {
            OutputConfiguration::class.java.getField("SURFACE_TYPE_MEDIA_CODEC").getInt(null)
        } catch (t: Throwable) { null }
        val mediaCodec = singles.filter { it.surfaceType == mediaCodecType }
        if (mediaCodec.size == 1) return mediaCodec[0] to null
        if (mediaCodec.size >= 2) return null to "ambiguous"   // ≥2 candidates → skip + log

        // layer 2: no type match; session has exactly 2 outputs with
        // different sizes → larger = record (record ≥ preview); tie → skip.
        if (singles.size == 2) {
            val a = singles[0]; val b = singles[1]
            if (a.width.toLong() * a.height != b.width.toLong() * b.height) {
                return (if (a.width.toLong() * a.height > b.width.toLong() * b.height) a else b) to null
            }
            return null to "ambiguous"
        }
        return null to "no media codec output"
    }

    private fun readFieldOrNull(target: Any?, name: String): Any? =
        try { readField(target, name) } catch (_: Throwable) { null }

    private fun isPick(pick: Any?, known: Any?, name: String): Boolean =
        pick != null && (pick === known || pick == known || pick == name)

    private fun pickName(pick: Any?, rec709: Any?, srgb: Any?, p3: Any?): String = when {
        isPick(pick, srgb, "sRGB") -> "sRGB"
        isPick(pick, p3, "P3 D65") -> "P3 D65"
        isPick(pick, rec709, "Rec.709") -> "Rec.709"
        else -> pick.toString()
    }

    // Answer before the original runs: this HAL never holds the two keys,
    // and getOrDefault would hand back its default argument instead of null.
    private fun cameraKeyCallback(): XC_MethodHook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            val name = keyName(param) ?: return
            val value = fabricate(name) ?: return
            Log.i(TAG, "intercept $name -> $value")
            param.setResult(value)
        }

        // Capabilities answer after the original: the value is the HAL's own
        // list plus COLOR_SPACE_PROFILES, not a replacement for it.
        override fun afterHookedMethod(param: MethodHookParam) {
            if (keyName(param) != CAPABILITIES_KEY) return
            val original = param.result as? ByteArray ?: return
            if (original.contains(COLOR_SPACE_PROFILES_CAPABILITY)) return
            val answer = original + COLOR_SPACE_PROFILES_CAPABILITY
            Log.i(TAG, "intercept $CAPABILITIES_KEY -> appended " +
                "COLOR_SPACE_PROFILES (now ${answer.size} entries)")
            param.setResult(answer)
        }
    }

    // XposedHelpers.getObjectField equivalent: the compile-time stub does
    // not expose it, and the fields read here (g->h, settings/f->q, pl5->f)
    // sit at the top of their classes — but walk anyway, one line.
    private fun readField(target: Any?, name: String): Any? {
        var cls: Class<*>? = target?.javaClass
        while (cls != null) {
            try {
                val field = cls.getDeclaredField(name)
                field.isAccessible = true
                return field.get(target)
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            }
        }
        throw NoSuchFieldException("${target?.javaClass?.name}.$name")
    }

    // getName() lives on the hidden CameraMetadata.Key base, so it is
    // invoked reflectively instead of typed against the SDK stubs.
    private fun keyName(param: XC_MethodHook.MethodHookParam): String? {        return try {
            val key = param.args?.getOrNull(0) ?: return null
            key.javaClass.getMethod("getName").invoke(key) as? String
        } catch (t: Throwable) {
            null
        }
    }

    // null leaves the original method alone.
    private fun fabricate(name: String): Any? = try {
        when (name) {
            COLOR_SPACE_PROFILES_KEY -> colorSpaceProfiles()
            // Empty triplets are legal: the constructor fills STANDARD in,
            // and "standard only" is the right answer — advertising HLG/HDR10
            // makes the app set dynamic range session parameters this HAL
            // rejects at record start (BmdCameraException).
            DYNAMIC_RANGE_PROFILES_KEY -> DynamicRangeProfiles(LongArray(0))
            else -> null
        }
    } catch (t: Throwable) {
        Log.e(TAG, "fabricate $name failed", t)
        null
    }

    // (profiles-map id, ImageFormat, dynamic-range bitmap) triplets. Android 16
    // pruned the map to UNSPECIFIED=-1, SRGB=0, DISPLAY_P3=7, BT2020_HLG=16 and
    // cameraserver converts only those three — any other id fails the session
    // with "Unsupported color space" and a black preview (BT709/4 did exactly
    // that). These two ids also equal ColorSpace.Named's ordinals, so both
    // numberings land on a convertible id. Each space is registered under both
    // session formats: a wrong format argument reads as "unsupported" and
    // hides the menu again without any log line of ours.
    private fun colorSpaceProfiles(): ColorSpaceProfiles {
        val spaces = longArrayOf(0L, 7L) // MAP_SRGB, MAP_DISPLAY_P3
        val formats = intArrayOf(ImageFormat.PRIVATE, ImageFormat.YUV_420_888)
        val elements = LongArray(spaces.size * formats.size * 3)
        var i = 0
        for (space in spaces) for (format in formats) {
            elements[i++] = space
            elements[i++] = format.toLong()
            elements[i++] = DynamicRangeProfiles.STANDARD
        }
        return ColorSpaceProfiles(elements)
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
