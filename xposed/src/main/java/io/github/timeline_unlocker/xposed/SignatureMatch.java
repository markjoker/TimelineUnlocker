package io.github.timeline_unlocker.xposed;

import java.util.List;

/**
 * 按 hook 侧同样的顺序（用户签名优先，再内置表）判断哪个签名能匹配某个 Maps 版本。
 * 不依赖 Android / Xposed API，方便单元测试；设置页用它显示匹配状态。
 */
final class SignatureMatch {
    /** 用户文本里解析出的签名条数。 */
    final int userCount;
    /** 第一个匹配的用户签名（如 {@code cgfs.J}），都不匹配时为 null。 */
    final String userMatch;
    /** 第一个匹配的内置签名，都不匹配时为 null。 */
    final String builtInMatch;

    private SignatureMatch(int userCount, String userMatch, String builtInMatch) {
        this.userCount = userCount;
        this.userMatch = userMatch;
        this.builtInMatch = builtInMatch;
    }

    static SignatureMatch evaluate(TimelineEntryTarget.ClassLookup lookup, String userText,
                                   String[][] builtIn) {
        List<String[]> user = SignatureTable.parse(userText);
        return new SignatureMatch(user.size(),
                firstMatch(lookup, user.toArray(new String[0][])),
                firstMatch(lookup, builtIn));
    }

    /** hook 实际会用的签名；都不匹配时为 null。 */
    String effective() {
        return userMatch != null ? userMatch : builtInMatch;
    }

    /**
     * 逐条匹配。目标类的方法签名引用了加载不到的类时，反射会抛 LinkageError，
     * 只跳过这一条，不影响后面的签名。
     */
    private static String firstMatch(TimelineEntryTarget.ClassLookup lookup, String[][] sigs) {
        for (String[] sig : sigs) {
            try {
                TimelineEntryTarget t = TimelineEntryTarget.resolve(lookup, new String[][]{sig});
                if (t != null) return t.signature;
            } catch (LinkageError e) {
                // 跳过
            }
        }
        return null;
    }
}
