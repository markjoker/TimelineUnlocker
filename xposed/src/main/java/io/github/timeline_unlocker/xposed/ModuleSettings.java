package io.github.timeline_unlocker.xposed;

/** 模块设置界面与 hook 进程共用的偏好文件名和键名。 */
final class ModuleSettings {

    static final String MODULE_PACKAGE = "io.github.timeline_unlocker.xposed";
    static final String PREFS_NAME = "settings";

    /** 强制显示 Google 地图里的「您的时间轴」入口，默认关闭。 */
    static final String KEY_FORCE_TIMELINE_ENTRY = "force_timeline_entry";
    static final boolean DEFAULT_FORCE_TIMELINE_ENTRY = false;

    /**
     * 用户提供的签名表（JSON 文本），优先于内置表。
     * 用来在地图更新、内置混淆名失效时手动适配，无需重新发版。
     * 格式见 {@link SignatureTable#parse(String)}。为空时只用内置表。
     */
    static final String KEY_USER_SIGNATURES = "user_signatures_json";
    static final String DEFAULT_USER_SIGNATURES = "";

    private ModuleSettings() {
    }
}
