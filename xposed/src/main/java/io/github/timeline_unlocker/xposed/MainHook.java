package io.github.timeline_unlocker.xposed;

import android.location.Location;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * 模块入口（libxposed 现代 API，见 META-INF/xposed/java_init.list）。
 * 框架在作用域内每个进程里实例化一次。
 */
public class MainHook extends XposedModule {
    static final String TAG = "TimelineUnlocker-X";

    private static final String PKG_GMS = "com.google.android.gms";
    private static final String PKG_GSF = "com.google.android.gsf";
    private static final String PKG_MAPS = "com.google.android.apps.maps";

    /** 每个进程只安装一次框架类 hook。 */
    private final AtomicBoolean frameworkHooksInstalled = new AtomicBoolean(false);
    private final AtomicBoolean mapsHooksInstalled = new AtomicBoolean(false);
    private volatile String processName;

    private static final String FAKE_MCC_MNC = "310030";
    private static final int FAKE_MCC = 310;
    private static final int FAKE_MNC = 30;
    // TelephonyManager.getSimCountryIso 等在 AOSP 中返回小写；
    // SubscriptionInfo.getCountryIso 的契约是大写（"the country iso in upper case"）。
    private static final String FAKE_ISO = "us";
    private static final String FAKE_ISO_SUBSCRIPTION = "US";

    void log(String fmt, Object... args) {
        log(Log.INFO, TAG, "[" + TAG + "] " + String.format(fmt, args));
    }

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        processName = param.getProcessName();
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        String pkg = param.getPackageName();
        if (!PKG_GMS.equals(pkg) && !PKG_GSF.equals(pkg) && !PKG_MAPS.equals(pkg)) {
            return;
        }
        log("loading package: %s (process=%s, first=%b)",
                pkg, processName, param.isFirstPackage());
        ClassLoader cl = param.getClassLoader();
        // GMS 的动态模块加载进进程时，框架会再次回调
        // （在地图进程里以 com.google.android.gms 出现）。
        // TelephonyManager / SubscriptionInfo / SystemProperties 是框架类，整个进程共用，
        // 只需安装一次。
        if (frameworkHooksInstalled.compareAndSet(false, true)) {
            hookTelephonyManager(cl);
            hookSubscriptionInfo(cl);
            hookSystemProperties(cl);
        } else {
            log("framework hooks already installed in this process, skip");
        }
        // 只在 Maps 进程里给 Location 做 WGS-84 -> GCJ-02 转换，
        // 修正"Maps 把国家当成 us 不再做坐标偏移"造成的小蓝点偏移。
        // GMS / GSF 不应用此转换，它们的位置上传链路使用真实 WGS-84。
        if (PKG_MAPS.equals(pkg) && param.isFirstPackage()
                && mapsHooksInstalled.compareAndSet(false, true)) {
            hookLocationGcj02();
            hookSemanticLocationPoint(cl);
            // 可选：强制显示「您的时间轴」入口（默认关闭，关闭时不 hook）。
            if (pkg.equals(processName)) {
                TimelineEntryHook.installIfEnabled(this, cl);
            }
        }
    }

    /**
     * 修 Timeline 历史点偏移：hook GMS SemanticLocation 的 PlaceCandidate$Point
     * 构造函数。Maps 反序列化 Timeline 数据（Visit / Activity 起终点）时都走它。
     *
     * 字段约定：lat/lng 以 latitudeE7 (int = double * 1e7) 表示。
     * 我们把 int 转成 double，做 WGS-84 -> GCJ-02，再放回 int。
     *
     * 这条路径只承载 Timeline 的 Visit/Activity 数据，所以不会污染
     * POI / Marker / 路线规划等其他用 LatLng 的地方。
     */
    private void hookSemanticLocationPoint(ClassLoader cl) {
        Class<?> point = findClassOrNull(
                "com.google.android.gms.semanticlocation.PlaceCandidate$Point", cl);
        if (point == null) {
            log("PlaceCandidate$Point not found");
            return;
        }
        XposedInterface.Hooker ctorHook = chain -> {
            Object[] args = chain.getArgs().toArray();
            if (args.length < 2) return chain.proceed();
            if (!(args[0] instanceof Integer) || !(args[1] instanceof Integer)) return chain.proceed();
            int latE7 = (Integer) args[0];
            int lngE7 = (Integer) args[1];
            if (latE7 < -900_000_000 || latE7 > 900_000_000
                    || lngE7 < -1_800_000_000 || lngE7 > 1_800_000_000) {
                return chain.proceed();
            }
            double lat = latE7 / 1e7;
            double lng = lngE7 / 1e7;
            if (!CoordTransform.shouldApplyGcj02(lat, lng)) return chain.proceed();
            double[] gcj = CoordTransform.wgs84ToGcj02(lat, lng);
            args[0] = (int) Math.round(gcj[0] * 1e7);
            args[1] = (int) Math.round(gcj[1] * 1e7);
            return chain.proceed(args);
        };
        int n = 0;
        for (Constructor<?> ctor : point.getDeclaredConstructors()) {
            try {
                hook(ctor).intercept(ctorHook);
                n++;
            } catch (Throwable t) {
                log("hook PlaceCandidate$Point ctor %s failed: %s", ctor, t);
            }
        }
        log("PlaceCandidate$Point GCJ-02 transform installed (%d ctor)", n);
    }

    /**
     * 在 Maps 进程里把 Location 的 lat/lng 透明转成 GCJ-02。
     * 用 thread-local 守卫避免 getLatitude/getLongitude 互相递归。
     */
    private void hookLocationGcj02() {
        final ThreadLocal<LocationTransformState> state =
                ThreadLocal.withInitial(LocationTransformState::new);
        XposedInterface.Hooker latHook = chain -> {
            Object result = chain.proceed();
            LocationTransformState current = state.get();
            if (current.inHook) return result;
            current.inHook = true;
            try {
                Location loc = (Location) chain.getThisObject();
                double lat = (Double) result;
                double lng = loc.getLongitude();
                current.cache.update(loc, lat, lng);
                return current.cache.transformedLatitude();
            } finally {
                current.inHook = false;
            }
        };
        XposedInterface.Hooker lngHook = chain -> {
            Object result = chain.proceed();
            LocationTransformState current = state.get();
            if (current.inHook) return result;
            current.inHook = true;
            try {
                Location loc = (Location) chain.getThisObject();
                double lng = (Double) result;
                double lat = loc.getLatitude();
                current.cache.update(loc, lat, lng);
                return current.cache.transformedLongitude();
            } finally {
                current.inHook = false;
            }
        };
        try {
            hook(Location.class.getDeclaredMethod("getLatitude")).intercept(latHook);
            hook(Location.class.getDeclaredMethod("getLongitude")).intercept(lngHook);
            log("Location GCJ-02 transform hooks installed");
        } catch (Throwable t) {
            log("hook Location lat/lng failed: %s", t);
        }
    }

    private static final class LocationTransformState {
        private final LocationTransformCache cache = new LocationTransformCache();
        private boolean inHook;
    }

    private void hookTelephonyManager(ClassLoader cl) {
        Class<?> tm = findClassOrNull("android.telephony.TelephonyManager", cl);
        if (tm == null) {
            log("TelephonyManager not found");
            return;
        }
        // 这些方法可能存在多种重载（无参 / int subId / String callingPackage 等），
        // 全部重载都返回伪造值。
        hookAllReturning(tm, "getSimCountryIso", FAKE_ISO);
        hookAllReturning(tm, "getNetworkCountryIso", FAKE_ISO);
        hookAllReturning(tm, "getSimOperator", FAKE_MCC_MNC);
        hookAllReturning(tm, "getNetworkOperator", FAKE_MCC_MNC);
        hookAllReturning(tm, "getSimOperatorNumeric", FAKE_MCC_MNC);
        hookAllReturning(tm, "getNetworkOperatorNumeric", FAKE_MCC_MNC);
        hookAllReturning(tm, "getSimOperatorNumericForPhone", FAKE_MCC_MNC);
        hookAllReturning(tm, "getNetworkOperatorForPhone", FAKE_MCC_MNC);
        hookAllReturning(tm, "getSimCountryIsoForPhone", FAKE_ISO);
        hookAllReturning(tm, "getNetworkCountryIsoForPhone", FAKE_ISO);
    }

    private void hookSubscriptionInfo(ClassLoader cl) {
        Class<?> subInfo = findClassOrNull("android.telephony.SubscriptionInfo", cl);
        if (subInfo == null) {
            log("SubscriptionInfo not found");
            return;
        }
        hookAllReturning(subInfo, "getCountryIso", FAKE_ISO_SUBSCRIPTION);
        hookAllReturning(subInfo, "getMccString", "310");
        hookAllReturning(subInfo, "getMncString", "030");
        hookAllReturning(subInfo, "getMcc", FAKE_MCC);
        hookAllReturning(subInfo, "getMnc", FAKE_MNC);
    }

    private void hookAllReturning(Class<?> clazz, String name, Object value) {
        try {
            XposedInterface.Hooker constant = chain -> value;
            int hooked = 0;
            for (Method method : clazz.getDeclaredMethods()) {
                if (method.getName().equals(name) && canReturn(method.getReturnType(), value)) {
                    hook(method).intercept(constant);
                    hooked++;
                }
            }
            if (hooked > 0) {
                log("hooked %d overload(s) of %s.%s -> %s",
                        hooked, clazz.getSimpleName(), name, value);
            }
        } catch (Throwable t) {
            log("hooking %s.%s failed: %s", clazz.getSimpleName(), name, t);
        }
    }

    private static boolean canReturn(Class<?> returnType, Object value) {
        if (returnType.isInstance(value)) return true;
        return (returnType == int.class && value instanceof Integer)
                || (returnType == long.class && value instanceof Long)
                || (returnType == boolean.class && value instanceof Boolean);
    }

    private void hookSystemProperties(ClassLoader cl) {
        Class<?> sp = findClassOrNull("android.os.SystemProperties", cl);
        if (sp == null) {
            log("SystemProperties not found");
            return;
        }
        // 拦 SystemProperties.get(String) / get(String, String)，
        // 命中 gsm.(sim.)?operator.(numeric|iso-country) 才直接返回伪造值、不调用原方法；
        // 其他 key 直接 proceed。这个方法在 GMS 里调用很频繁，所以未命中时尽量少做事。
        XposedInterface.Hooker spHook = chain -> {
            Object key = chain.getArg(0);
            if (key instanceof String) {
                String fake = SpoofedSystemProperties.valueFor((String) key, FAKE_MCC_MNC, FAKE_ISO);
                if (fake != null) return fake;
            }
            return chain.proceed();
        };
        try {
            hook(sp.getDeclaredMethod("get", String.class)).intercept(spHook);
        } catch (Throwable t) {
            log("hook SystemProperties.get(String) failed: %s", t);
        }
        try {
            hook(sp.getDeclaredMethod("get", String.class, String.class)).intercept(spHook);
        } catch (Throwable t) {
            log("hook SystemProperties.get(String,String) failed: %s", t);
        }
    }

    /** 不初始化类；找不到返回 null。 */
    static Class<?> findClassOrNull(String name, ClassLoader cl) {
        try {
            return Class.forName(name, false, cl);
        } catch (Throwable t) {
            return null;
        }
    }
}
