package com.example.iosvolume

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

class XposedEntry : IXposedHookLoadPackage {
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != "com.example.iosvolume") return
        val setTrue = object : XC_MethodHook() {
            override fun afterHookedMethod(param: XC_MethodHook.MethodHookParam) {
                param.result = true
            }
        }
        try {
            XposedHelpers.findAndHookMethod("com.example.iosvolume.ModuleState", lpparam.classLoader, "active", setTrue)
        } catch (t: Throwable) {}
        try {
            XposedHelpers.findAndHookMethod("android.view.WindowManagerImpl", lpparam.classLoader, "isCrossWindowBlurEnabled", setTrue)
        } catch (t: Throwable) {}
    }
}
