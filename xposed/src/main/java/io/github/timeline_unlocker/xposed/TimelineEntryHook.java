package io.github.timeline_unlocker.xposed;

import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 可选功能：强制 Google 地图显示「您的时间轴」入口。
 *
 * 地图是否在头像菜单里显示时间轴入口，由服务器下发的 ClientParameters 里的一个
 * 布尔开关决定。中国大陆定位环境下服务器可能不下发它，即使 GMS 已在本机正常记录，
 * 地图也会隐藏入口。开启本选项后，在读取该配置对象的 getter 返回时把开关改成 true。
 * 只影响地图界面，不改定位、不改记录。
 *
 * 默认关闭；关闭时不安装任何 hook。
 */
final class TimelineEntryHook {

    private static final String TAG = "TimelineUnlocker-X";

    private TimelineEntryHook() {
    }

    private static void log(String fmt, Object... args) {
        XposedBridge.log("[" + TAG + "] " + String.format(fmt, args));
    }

    /** 在 Maps 主进程调用。 */
    static void installIfEnabled(final ClassLoader cl) {
        if (!isEnabled()) {
            log("force timeline entry: disabled, skip");
            return;
        }

        TimelineEntryTarget target = TimelineEntryTarget.resolve(
                name -> XposedHelpers.findClassIfExists(name, cl));
        if (target == null) {
            log("force timeline entry: no matching signature for this Maps version; nothing hooked");
            return;
        }

        final TimelineEntryTarget t = target;
        XC_MethodHook force = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    t.forceOn(param.getResult());
                } catch (Throwable e) {
                    log("force timeline entry: set %s failed: %s", t.signature, e);
                }
            }
        };

        int hooked = 0;
        for (Method m : t.getters) {
            try {
                XposedBridge.hookMethod(m, force);
                hooked++;
            } catch (Throwable e) {
                log("force timeline entry: hook %s.%s failed: %s",
                        m.getDeclaringClass().getName(), m.getName(), e);
            }
        }
        log("force timeline entry: installed %d getter hook(s) for %s", hooked, t.signature);
    }

    private static boolean isEnabled() {
        try {
            XSharedPreferences prefs = new XSharedPreferences(
                    ModuleSettings.MODULE_PACKAGE, ModuleSettings.PREFS_NAME);
            if (!prefs.getFile().canRead()) {
                // 从未打开过设置界面，或框架不支持新版 XSharedPreferences：按默认值处理。
                return ModuleSettings.DEFAULT_FORCE_TIMELINE_ENTRY;
            }
            return prefs.getBoolean(ModuleSettings.KEY_FORCE_TIMELINE_ENTRY,
                    ModuleSettings.DEFAULT_FORCE_TIMELINE_ENTRY);
        } catch (Throwable e) {
            log("force timeline entry: read settings failed: %s", e);
            return ModuleSettings.DEFAULT_FORCE_TIMELINE_ENTRY;
        }
    }
}
