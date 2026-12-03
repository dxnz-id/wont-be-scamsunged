package com.liveblur;

import android.util.Log;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class Hook implements IXposedHookLoadPackage {
    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;
        Log.i("LiveBlur", "loaded in " + lpparam.packageName);

        try {
            XposedHelpers.findAndHookMethod(
                "com.samsung.android.feature.SemFloatingFeature",
                lpparam.classLoader,
                "getBoolean", String.class,
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        String key = (String) param.args[0];
                        if (key != null && key.contains("3D_SURFACE_TRANSITION_FLAG")) {
                            Log.i("LiveBlur", "intercept " + key + " -> true");
                            param.setResult(true);
                        }
                    }
                }
            );
            Log.i("LiveBlur", "hook installed");
        } catch (Throwable t) {
            Log.e("LiveBlur", "hook failed", t);
        }
    }
}
