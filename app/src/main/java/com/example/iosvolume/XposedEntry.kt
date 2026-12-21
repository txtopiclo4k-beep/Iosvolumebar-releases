package com.example.iosvolume

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

class XposedEntry : IXposedHookLoadPackage {
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        when (lpparam.packageName) {
            "com.example.iosvolume" -> {
                val setTrue = object : XC_MethodHook() {
                    override fun afterHookedMethod(param: XC_MethodHook.MethodHookParam) {
                        param.result = true
                    }
                }
                try {
                    XposedHelpers.findAndHookMethod("com.example.iosvolume.ModuleState", lpparam.classLoader, "active", setTrue)
                } catch (t: Throwable) {}
            }
            "com.android.systemui" -> {
                try {
                    SysUiHook.install(lpparam.classLoader)
                } catch (t: Throwable) {
                    XposedBridge.log(t)
                }
            }
        }
    }
}
