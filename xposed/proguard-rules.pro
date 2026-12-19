# libxposed API 是 compileOnly，它自带的 consumer 规则不会生效，这里手动补上：
# 框架按 META-INF/xposed/java_init.list 里的类名反射实例化入口类。
-adaptresourcefilecontents META-INF/xposed/java_init.list
-keep public class * extends io.github.libxposed.api.XposedModule {
    public <init>();
}

# 只裁剪不混淆：LSPosed 日志里的异常堆栈保持可读。
-dontobfuscate
