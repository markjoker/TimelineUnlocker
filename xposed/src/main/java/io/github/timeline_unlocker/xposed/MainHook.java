package io.github.timeline_unlocker.xposed;

import android.location.Location;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class MainHook implements IXposedHookLoadPackage {

    private static final String TAG = "TimelineUnlocker-X";

    /** 每个进程只安装一次框架类 hook。 */
    private static final AtomicBoolean FRAMEWORK_HOOKS_INSTALLED = new AtomicBoolean(false);

    private static final String FAKE_MCC_MNC = "310030";
    private static final int FAKE_MCC = 310;
    private static final int FAKE_MNC = 30;
    // TelephonyManager.getSimCountryIso 等在 AOSP 中返回小写；
    // SubscriptionInfo.getCountryIso 的契约是大写（"the country iso in upper case"）。
    private static final String FAKE_ISO = "us";
    private static final String FAKE_ISO_SUBSCRIPTION = "US";

    private static void log(String fmt, Object... args) {
        XposedBridge.log("[" + TAG + "] " + String.format(fmt, args));
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        String pkg = lpparam.packageName;
        if (!"com.google.android.gms".equals(pkg)
                && !"com.google.android.gsf".equals(pkg)
                && !"com.google.android.apps.maps".equals(pkg)) {
            return;
        }

        log("loading package: %s (process=%s, first=%b)",
                pkg, lpparam.processName, lpparam.isFirstApplication);

        ClassLoader cl = lpparam.classLoader;
        // GMS 的动态模块加载进进程时，框架会再次回调 handleLoadPackage
        // （同一个 GMS 进程里出现两次，或在地图进程里以 com.google.android.gms 出现）。
        // TelephonyManager / SubscriptionInfo / SystemProperties 是框架类，整个进程共用，
        // 只需安装一次。
        if (FRAMEWORK_HOOKS_INSTALLED.compareAndSet(false, true)) {
            hookTelephonyManager(cl);
            hookSubscriptionInfo(cl);
            hookSystemProperties(cl);
        } else {
            log("framework hooks already installed in this process, skip");
        }

        // 只在 Maps 进程里给 Location 做 WGS-84 -> GCJ-02 转换，
        // 修正"Maps 把国家当成 us 不再做坐标偏移"造成的小蓝点偏移。
        // GMS / GSF 不应用此转换，它们的位置上传链路使用真实 WGS-84。
        if ("com.google.android.apps.maps".equals(pkg) && lpparam.isFirstApplication) {
            hookLocationGcj02();
            hookSemanticLocationPoint(cl);
            // 可选：强制显示「您的时间轴」入口（默认关闭，关闭时不 hook）。
            if (pkg.equals(lpparam.processName)) {
                TimelineEntryHook.installIfEnabled(cl);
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
        Class<?> point;
        try {
            point = XposedHelpers.findClass(
                    "com.google.android.gms.semanticlocation.PlaceCandidate$Point", cl);
        } catch (Throwable t) {
            log("PlaceCandidate$Point not found: %s", t);
            return;
        }

        XC_MethodHook ctorHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                Object[] args = param.args;
                if (args.length < 2) return;
                if (!(args[0] instanceof Integer) || !(args[1] instanceof Integer)) return;
                int latE7 = (Integer) args[0];
                int lngE7 = (Integer) args[1];
                if (latE7 < -900_000_000 || latE7 > 900_000_000
                        || lngE7 < -1_800_000_000 || lngE7 > 1_800_000_000) {
                    return;
                }
                double lat = latE7 / 1e7;
                double lng = lngE7 / 1e7;
                if (!CoordTransform.shouldApplyGcj02(lat, lng)) return;
                double[] gcj = CoordTransform.wgs84ToGcj02(lat, lng);
                args[0] = (int) Math.round(gcj[0] * 1e7);
                args[1] = (int) Math.round(gcj[1] * 1e7);
            }
        };

        try {
            int n = XposedBridge.hookAllConstructors(point, ctorHook).size();
            log("PlaceCandidate$Point GCJ-02 transform installed (%d ctor)", n);
        } catch (Throwable t) {
            log("hook PlaceCandidate$Point failed: %s", t);
        }
    }

    /**
     * 在 Maps 进程里把 Location 的 lat/lng 透明转成 GCJ-02。
     * 用 thread-local 守卫避免 getLatitude/getLongitude 互相递归。
     */
    private void hookLocationGcj02() {
        final ThreadLocal<LocationTransformState> state =
                ThreadLocal.withInitial(LocationTransformState::new);

        XC_MethodHook latHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                LocationTransformState current = state.get();
                if (current.inHook) return;
                current.inHook = true;
                try {
                    Location loc = (Location) param.thisObject;
                    double lat = (Double) param.getResult();
                    double lng = loc.getLongitude();
                    current.cache.update(loc, lat, lng);
                    param.setResult(current.cache.transformedLatitude());
                } finally {
                    current.inHook = false;
                }
            }
        };

        XC_MethodHook lngHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                LocationTransformState current = state.get();
                if (current.inHook) return;
                current.inHook = true;
                try {
                    Location loc = (Location) param.thisObject;
                    double lng = (Double) param.getResult();
                    double lat = loc.getLatitude();
                    current.cache.update(loc, lat, lng);
                    param.setResult(current.cache.transformedLongitude());
                } finally {
                    current.inHook = false;
                }
            }
        };

        try {
            XposedHelpers.findAndHookMethod(Location.class, "getLatitude", latHook);
            XposedHelpers.findAndHookMethod(Location.class, "getLongitude", lngHook);
            log("Location GCJ-02 transform hooks installed");
        } catch (Throwable t) {
            log("hook Location lat/lng failed: %s", t);
        }
    }

    private static final class LocationTransformState {
        private final LocationTransformCache cache = new LocationTransformCache();
        private boolean inHook;
    }

    private static XC_MethodReplacement constReplacement(final Object value) {
        return new XC_MethodReplacement() {
            @Override
            protected Object replaceHookedMethod(MethodHookParam param) {
                return value;
            }
        };
    }

    private void hookTelephonyManager(ClassLoader cl) {
        Class<?> tm;
        try {
            tm = XposedHelpers.findClass("android.telephony.TelephonyManager", cl);
        } catch (Throwable t) {
            log("TelephonyManager not found: %s", t);
            return;
        }

        // 这些方法可能存在多种重载（无参 / int subId / String callingPackage 等）
        // 用 hookAllMethods 一网打尽，每个都返回伪造值。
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
        Class<?> subInfo;
        try {
            subInfo = XposedHelpers.findClass("android.telephony.SubscriptionInfo", cl);
        } catch (Throwable t) {
            log("SubscriptionInfo not found: %s", t);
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
            int hooked = 0;
            for (Method method : clazz.getDeclaredMethods()) {
                if (method.getName().equals(name) && canReturn(method.getReturnType(), value)) {
                    XposedBridge.hookMethod(method, constReplacement(value));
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
        Class<?> sp;
        try {
            sp = XposedHelpers.findClass("android.os.SystemProperties", cl);
        } catch (Throwable t) {
            log("SystemProperties not found: %s", t);
            return;
        }

        // 拦 SystemProperties.get(String) / get(String, String)，
        // 命中 gsm.(sim.)?operator.(numeric|iso-country) 才在调用前直接给出伪造值；
        // 其他 key 不设置结果，原方法照常执行，不经过 invokeOriginalMethod 反射。
        // 这个方法在 GMS 里调用很频繁，所以未命中时尽量少做事。
        XC_MethodHook spHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                Object key = param.args[0];
                if (!(key instanceof String)) return;
                String fake = SpoofedSystemProperties.valueFor((String) key, FAKE_MCC_MNC, FAKE_ISO);
                if (fake != null) {
                    param.setResult(fake);
                }
            }
        };

        try {
            XposedHelpers.findAndHookMethod(sp, "get", String.class, spHook);
        } catch (Throwable t) {
            log("hook SystemProperties.get(String) failed: %s", t);
        }
        try {
            XposedHelpers.findAndHookMethod(sp, "get", String.class, String.class, spHook);
        } catch (Throwable t) {
            log("hook SystemProperties.get(String,String) failed: %s", t);
        }
    }

}
