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

        TimelineEntryTarget.ClassLookup lookup =
                name -> XposedHelpers.findClassIfExists(name, cl);

        // 优先用用户在设置页提供的签名（手动输入 / 导入 JSON），失效时回退到内置表。
        java.util.List<String[]> userSigs = SignatureTable.parse(readUserSignatures());
        TimelineEntryTarget target = null;
        if (!userSigs.isEmpty()) {
            target = TimelineEntryTarget.resolve(lookup, userSigs.toArray(new String[0][]));
            if (target != null) {
                log("force timeline entry: using user signature %s", target.signature);
            } else {
                log("force timeline entry: %d user signature(s) present but none matched this Maps version",
                        userSigs.size());
            }
        }
        if (target == null) {
            if (TimelineEntryTarget.builtInSignatures().length == 0) {
                log("force timeline entry: built-in signature table %s is missing or empty",
                        TimelineEntryTarget.SIGNATURES_RESOURCE);
            }
            target = TimelineEntryTarget.resolve(lookup);
        }
        if (target == null) {
            log("force timeline entry: no matching signature for this Maps version; "
                    + "update the signature in module settings, nothing hooked");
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
            XSharedPreferences prefs = openPrefs();
            if (prefs == null) {
                return ModuleSettings.DEFAULT_FORCE_TIMELINE_ENTRY;
            }
            return prefs.getBoolean(ModuleSettings.KEY_FORCE_TIMELINE_ENTRY,
                    ModuleSettings.DEFAULT_FORCE_TIMELINE_ENTRY);
        } catch (Throwable e) {
            log("force timeline entry: read settings failed: %s", e);
            return ModuleSettings.DEFAULT_FORCE_TIMELINE_ENTRY;
        }
    }

    private static String readUserSignatures() {
        try {
            XSharedPreferences prefs = openPrefs();
            if (prefs == null) return ModuleSettings.DEFAULT_USER_SIGNATURES;
            return prefs.getString(ModuleSettings.KEY_USER_SIGNATURES,
                    ModuleSettings.DEFAULT_USER_SIGNATURES);
        } catch (Throwable e) {
            log("force timeline entry: read user signatures failed: %s", e);
            return ModuleSettings.DEFAULT_USER_SIGNATURES;
        }
    }

    private static XSharedPreferences openPrefs() {
        XSharedPreferences prefs = new XSharedPreferences(
                ModuleSettings.MODULE_PACKAGE, ModuleSettings.PREFS_NAME);
        // 从未打开过设置界面，或框架不支持新版 XSharedPreferences：当作没有配置。
        return prefs.getFile().canRead() ? prefs : null;
    }
}
