package de.robv.android.xposed;

public class XposedHelpers {
    // return type must match the runtime framework exactly (XC_MethodHook.Unhook),
    // otherwise dex method resolution fails with NoSuchMethodError
    public static XC_MethodHook.Unhook findAndHookMethod(String className, ClassLoader classLoader,
                                          String methodName, Object... parameterTypesAndCallback) {
        // stub — real implementation provided by LSPosed at runtime
        return null;
    }
}
