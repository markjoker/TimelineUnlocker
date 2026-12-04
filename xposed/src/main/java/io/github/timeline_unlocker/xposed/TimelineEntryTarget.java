package io.github.timeline_unlocker.xposed;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Maps 里"是否显示时间轴入口"开关的定位结果（混淆名按版本表匹配）。
 *
 * 不依赖 Xposed API，方便单元测试；真正的 hook 在 {@link TimelineEntryHook}。
 */
final class TimelineEntryTarget {

    /** 按名字查类，找不到返回 null。 */
    interface ClassLookup {
        Class<?> find(String name);
    }

    /**
     * 每个已知 Maps 版本一行：{配置类, 布尔开关字段, getter 类 1, getter 方法 1, getter 类 2, getter 方法 2, ...}。
     * Maps 升级后混淆名会变，追加新行即可，加载时按顺序匹配第一个完整命中的。
     */
    static final String[][] SIGNATURES = {
            // 均由 scripts/extract-signature.sh 从对应 base.apk 提取（开关 = ClientParameters proto 字段 136）。
            // Google Maps 25.44.10.824313610
            {"ccwd", "J", "axmz", "getEnableFeatureParameters", "mhm", "b"},
            // Google Maps 26.44.06.1006895251
            {"cfrl", "J", "aylq", "L", "ngl", "b"},
            // Google Maps 26.47.00.1022347503
            {"cgcg", "J", "aywq", "L", "nbs", "c"},
            // Google Maps 26.48.00.1027729593
            {"cgdd", "J", "ayzf", "L", "nci", "c"},
    };

    final String signature;
    final Class<?> configClass;
    final Field flag;
    final List<Method> getters;

    private TimelineEntryTarget(String signature, Class<?> configClass, Field flag, List<Method> getters) {
        this.signature = signature;
        this.configClass = configClass;
        this.flag = flag;
        this.getters = Collections.unmodifiableList(getters);
    }

    static TimelineEntryTarget resolve(ClassLookup lookup) {
        return resolve(lookup, SIGNATURES);
    }

    /**
     * 返回第一个满足条件的签名：配置类存在、开关是非 static 的 boolean 字段、
     * 至少有一个无参且返回配置类的 getter。都不满足时返回 null。
     */
    static TimelineEntryTarget resolve(ClassLookup lookup, String[][] signatures) {
        for (String[] sig : signatures) {
            TimelineEntryTarget target = tryResolve(lookup, sig);
            if (target != null) return target;
        }
        return null;
    }

    private static TimelineEntryTarget tryResolve(ClassLookup lookup, String[] sig) {
        if (sig.length < 4 || sig.length % 2 != 0) return null;
        Class<?> config = lookup.find(sig[0]);
        if (config == null) return null;

        Field flag;
        try {
            flag = config.getDeclaredField(sig[1]);
        } catch (NoSuchFieldException e) {
            return null;
        }
        if (flag.getType() != boolean.class || Modifier.isStatic(flag.getModifiers())) return null;

        List<Method> getters = new ArrayList<>();
        for (int i = 2; i + 1 < sig.length; i += 2) {
            Class<?> owner = lookup.find(sig[i]);
            if (owner == null) continue;
            for (Method m : owner.getDeclaredMethods()) {
                if (m.getName().equals(sig[i + 1])
                        && m.getReturnType() == config
                        && m.getParameterTypes().length == 0
                        && !Modifier.isAbstract(m.getModifiers())) {
                    getters.add(m);
                }
            }
        }
        if (getters.isEmpty()) return null;

        flag.setAccessible(true);
        return new TimelineEntryTarget(sig[0] + "." + sig[1], config, flag, getters);
    }

    /** 把配置对象里的开关设为 true；不是配置类实例时什么都不做。 */
    boolean forceOn(Object config) throws IllegalAccessException {
        if (!configClass.isInstance(config)) return false;
        flag.setBoolean(config, true);
        return true;
    }
}
