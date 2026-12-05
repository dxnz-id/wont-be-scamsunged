package de.robv.android.xposed;

import java.lang.reflect.Member;

public class XposedBridge {
    // return type must match the runtime framework exactly (XC_MethodHook.Unhook),
    // otherwise dex method resolution fails with NoSuchMethodError
    public static XC_MethodHook.Unhook hookMethod(Member hookMethod, XC_MethodHook callback) {
        // stub — real implementation provided by LSPosed at runtime
        return null;
    }
}
