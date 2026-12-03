package com.liveblur;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class Hook implements IXposedHookLoadPackage {
    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;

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
                            param.setResult(true);
                        }
                    }
                }
            );
        } catch (Throwable t) {
            // class/method not found — fail silently, don't crash SystemUI
        }
    }
}
