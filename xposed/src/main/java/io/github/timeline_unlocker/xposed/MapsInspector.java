package io.github.timeline_unlocker.xposed;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import androidx.core.content.pm.PackageInfoCompat;

/**
 * 在模块 app 进程里加载已安装 Google 地图的代码（只加载类、不初始化、不运行），
 * 让设置页用和 hook 完全相同的逻辑检查签名是否匹配。
 *
 * 需要 manifest 里声明对地图包的 {@code <queries>}。必须在后台线程调用。
 */
final class MapsInspector {
    static final String MAPS_PACKAGE = "com.google.android.apps.maps";

    /** 一次加载结果：地图版本和它的类加载器。 */
    static final class Snapshot {
        final String versionName;
        final long versionCode;
        final long lastUpdateTime;
        final ClassLoader classLoader;

        private Snapshot(PackageInfo info, ClassLoader classLoader) {
            this.versionName = info.versionName == null ? "" : info.versionName;
            this.versionCode = PackageInfoCompat.getLongVersionCode(info);
            this.lastUpdateTime = info.lastUpdateTime;
            this.classLoader = classLoader;
        }

        TimelineEntryTarget.ClassLookup lookup() {
            return TimelineEntryTarget.ClassLookup.of(classLoader);
        }

        /** 只显示前三段（如 26.49.00），完整版本号太长。 */
        String shortVersion() {
            String[] parts = versionName.split("\\.");
            if (parts.length <= 3) return versionName;
            return parts[0] + "." + parts[1] + "." + parts[2];
        }
    }

    private static Snapshot cached;

    private MapsInspector() {
    }

    /**
     * 返回当前安装的地图；地图没更新时复用上次的类加载器。
     *
     * @throws PackageManager.NameNotFoundException 地图未安装（或不可见）
     */
    static synchronized Snapshot load(Context context) throws PackageManager.NameNotFoundException {
        PackageInfo info = context.getPackageManager().getPackageInfo(MAPS_PACKAGE, 0);
        Snapshot s = cached;
        if (s != null && s.versionCode == PackageInfoCompat.getLongVersionCode(info)
                && s.lastUpdateTime == info.lastUpdateTime) {
            return s;
        }
        Context maps = context.createPackageContext(MAPS_PACKAGE,
                Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
        s = new Snapshot(info, maps.getClassLoader());
        cached = s;
        return s;
    }
}
