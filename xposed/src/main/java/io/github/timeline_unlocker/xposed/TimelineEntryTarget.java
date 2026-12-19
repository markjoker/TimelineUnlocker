package io.github.timeline_unlocker.xposed;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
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

        /**
         * 从类加载器按名字查类（不初始化）。hook 进程和模块 app 进程共用，
         * 所以这里不能引用 MainHook 等依赖 Xposed API 的类：模块 app 进程里没有 Xposed API，
         * 一碰就会抛 NoClassDefFoundError。
         */
        static ClassLookup of(ClassLoader cl) {
            return name -> {
                try {
                    return Class.forName(name, false, cl);
                } catch (ClassNotFoundException e) {
                    return null;
                }
            };
        }
    }

    /**
     * 内置签名表，随模块 APK 打包的 Java 资源，源文件在
     * {@code xposed/src/main/resources/timeline_signatures.json}。
     *
     * 每个已知 Maps 版本一项，格式同设置页的 JSON 签名（见 {@link SignatureTable}）。
     * 均由 scripts/extract-signature.sh 从对应 base.apk 提取（开关 = ClientParameters proto 字段 136），
     * 加 {@code --write} 可直接追加到该文件。加载时按顺序匹配第一个完整命中的。
     */
    static final String SIGNATURES_RESOURCE = "/timeline_signatures.json";

    private static volatile String[][] builtIn;

    /** 内置表；资源缺失或读取失败时返回空表，不抛异常。每个进程只读一次。 */
    static String[][] builtInSignatures() {
        String[][] table = builtIn;
        if (table == null) {
            table = load(TimelineEntryTarget.class.getResourceAsStream(SIGNATURES_RESOURCE));
            builtIn = table;
        }
        return table;
    }

    /** 从 JSON 流解析签名表并关闭流；流为 null 或读取失败时返回空表。 */
    static String[][] load(InputStream in) {
        if (in == null) return new String[0][];
        try (InputStream s = in) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = s.read(chunk)) != -1) buf.write(chunk, 0, n);
            String text = new String(buf.toByteArray(), StandardCharsets.UTF_8);
            return SignatureTable.parse(text).toArray(new String[0][]);
        } catch (IOException | RuntimeException e) {
            return new String[0][];
        }
    }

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
        return resolve(lookup, builtInSignatures());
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
