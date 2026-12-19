package io.github.timeline_unlocker.xposed;

import android.content.SharedPreferences;

import java.lang.reflect.Method;
import java.util.List;

import io.github.libxposed.api.XposedInterface;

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
    private TimelineEntryHook() {
    }

    /** 在 Maps 主进程调用。 */
    static void installIfEnabled(final MainHook module, final ClassLoader cl) {
        SharedPreferences prefs = openPrefs(module);
        if (!isEnabled(module, prefs)) {
            module.log("force timeline entry: disabled, skip");
            return;
        }
        TimelineEntryTarget.ClassLookup lookup = TimelineEntryTarget.ClassLookup.of(cl);
        // 优先用用户在设置页提供的签名（手动输入 / 导入 JSON），失效时回退到内置表。
        List<String[]> userSigs = SignatureTable.parse(readUserSignatures(module, prefs));
        TimelineEntryTarget target = null;
        if (!userSigs.isEmpty()) {
            target = TimelineEntryTarget.resolve(lookup, userSigs.toArray(new String[0][]));
            if (target != null) {
                module.log("force timeline entry: using user signature %s", target.signature);
            } else {
                module.log("force timeline entry: %d user signature(s) present but none matched this Maps version",
                        userSigs.size());
            }
        }
        if (target == null) {
            if (TimelineEntryTarget.builtInSignatures().length == 0) {
                module.log("force timeline entry: built-in signature table %s is missing or empty",
                        TimelineEntryTarget.SIGNATURES_RESOURCE);
            }
            target = TimelineEntryTarget.resolve(lookup);
        }
        if (target == null) {
            module.log("force timeline entry: no matching signature for this Maps version; "
                    + "update the signature in module settings, nothing hooked");
            return;
        }
        final TimelineEntryTarget t = target;
        XposedInterface.Hooker force = chain -> {
            Object result = chain.proceed();
            try {
                t.forceOn(result);
            } catch (Throwable e) {
                module.log("force timeline entry: set %s failed: %s", t.signature, e);
            }
            return result;
        };
        int hooked = 0;
        for (Method m : t.getters) {
            try {
                module.hook(m).intercept(force);
                hooked++;
            } catch (Throwable e) {
                module.log("force timeline entry: hook %s.%s failed: %s",
                        m.getDeclaringClass().getName(), m.getName(), e);
            }
        }
        module.log("force timeline entry: installed %d getter hook(s) for %s", hooked, t.signature);
    }

    private static boolean isEnabled(MainHook module, SharedPreferences prefs) {
        if (prefs == null) return ModuleSettings.DEFAULT_FORCE_TIMELINE_ENTRY;
        try {
            return prefs.getBoolean(ModuleSettings.KEY_FORCE_TIMELINE_ENTRY,
                    ModuleSettings.DEFAULT_FORCE_TIMELINE_ENTRY);
        } catch (Throwable e) {
            module.log("force timeline entry: read settings failed: %s", e);
            return ModuleSettings.DEFAULT_FORCE_TIMELINE_ENTRY;
        }
    }

    private static String readUserSignatures(MainHook module, SharedPreferences prefs) {
        if (prefs == null) return ModuleSettings.DEFAULT_USER_SIGNATURES;
        try {
            return prefs.getString(ModuleSettings.KEY_USER_SIGNATURES,
                    ModuleSettings.DEFAULT_USER_SIGNATURES);
        } catch (Throwable e) {
            module.log("force timeline entry: read user signatures failed: %s", e);
            return ModuleSettings.DEFAULT_USER_SIGNATURES;
        }
    }

    /** 框架保存的 Remote Preferences（hook 进程里只读）；框架不支持时返回 null，当作没有配置。 */
    private static SharedPreferences openPrefs(MainHook module) {
        try {
            return module.getRemotePreferences(ModuleSettings.PREFS_NAME);
        } catch (Throwable e) {
            module.log("force timeline entry: remote preferences unavailable: %s", e);
            return null;
        }
    }
}
