package com.liveblur;

import android.util.Log;

import java.lang.reflect.Method;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class Hook implements IXposedHookLoadPackage {
    private static final String TARGET_CLASS = "com.samsung.android.feature.SemFloatingFeature";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;
        Log.i("LiveBlur", "loaded in " + lpparam.packageName);

        XC_MethodHook callback = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                String key = (String) param.args[0];
                if (key != null && key.contains("3D_SURFACE_TRANSITION_FLAG")) {
                    Log.i("LiveBlur", "intercept " + key + " -> true");
                    param.setResult(true);
                }
            }
        };

        boolean hooked = false;
        try {
            XposedHelpers.findAndHookMethod(
                TARGET_CLASS, lpparam.classLoader, "getBoolean", String.class, callback);
            Log.i("LiveBlur", "hook installed (direct)");
            hooked = true;
        } catch (Throwable t) {
            Log.w("LiveBlur", "direct call failed, trying reflection", t);
        }

        if (!hooked) try {
            // reflection matches by name+params only, immune to return-type mismatch
            Class<?> xh = Class.forName("de.robv.android.xposed.XposedHelpers");
            Method m = xh.getMethod("findAndHookMethod",
                    String.class, ClassLoader.class, String.class, Object[].class);
            m.invoke(null, TARGET_CLASS, lpparam.classLoader, "getBoolean",
                    new Object[] { String.class, callback });
            Log.i("LiveBlur", "hook installed (reflection)");
        } catch (Throwable t2) {
            Log.e("LiveBlur", "reflection failed too", t2);
            try {
                Class<?> xh = Class.forName("de.robv.android.xposed.XposedHelpers");
                for (Method m : xh.getDeclaredMethods()) {
                    String n = m.getName();
                    if (n.contains("findAndHook") || n.equals("hookMethod"))
                        Log.e("LiveBlur", "runtime API candidate: " + m);
                }
            } catch (Throwable ignored) { }
        }

        // CoreRune.<clinit> runs before this hook can take effect (zygote preload),
        // so its blur flags are already false in this process - force them on.
        forceCoreRuneFlag(lpparam.classLoader, "FW_WINDOW_BLUR_SUPPORTED");
        forceCoreRuneFlag(lpparam.classLoader, "FW_STACKED_BLUR_SUPPORTED");
    }

    private static void forceCoreRuneFlag(ClassLoader cl, String name) {
        try {
            Class<?> cr = Class.forName("com.samsung.android.rune.CoreRune", true, cl);
            java.lang.reflect.Field f = cr.getDeclaredField(name);
            if (f.getBoolean(null)) {
                Log.i("LiveBlur", name + " already true");
                return;
            }
            try {
                f.setAccessible(true);
                f.setBoolean(null, true);
            } catch (Throwable ignored) { }
            if (!f.getBoolean(null)) {
                // static final: route around the final-write check via Unsafe
                Class<?> u = Class.forName("sun.misc.Unsafe");
                java.lang.reflect.Field uf = u.getDeclaredField("theUnsafe");
                uf.setAccessible(true);
                Object unsafe = uf.get(null);
                long off = (Long) u.getMethod("objectFieldOffset", java.lang.reflect.Field.class)
                        .invoke(unsafe, f);
                u.getMethod("putBoolean", Object.class, long.class, boolean.class)
                        .invoke(unsafe, null, off, true);
            }
            Log.i("LiveBlur", "force " + name + " -> " + f.getBoolean(null));
        } catch (Throwable t) {
            Log.e("LiveBlur", "force " + name + " failed", t);
        }
    }
}
