package io.github.timeline_unlocker.xposed;

import java.util.ArrayList;
import java.util.List;

/**
 * 解析用户提供的签名表，得到可供 {@link TimelineEntryTarget#resolve} 使用的
 * {@code String[][]}（每行：{配置类, 布尔字段, getter类1, getter方法1, ...}）。
 *
 * 支持两种写法，用户在设置页粘贴其一即可：
 *
 * 1) 紧凑行（每行一个签名，最省事）：
 *    {@code 配置类|字段|getter类1.方法1,getter类2.方法2}
 *    例：{@code cgcg|J|aywq.L,nbs.c}
 *    行内可带注释：{@code # 开头}的行忽略；{@code |} 后多余空白会去掉。
 *
 * 2) JSON 数组（方便从脚本/文件导入，可带版本备注）：
 *    [{"maps":"26.47.00","config":"cgcg","field":"J","getters":["aywq.L","nbs.c"]}]
 *
 * 为保证可单元测试且不引入依赖，这里用一个只认本格式的最小 JSON 解析器，
 * 不追求通用 JSON 兼容：只处理数组、对象、字符串、字符串数组。
 */
final class SignatureTable {

    private SignatureTable() {
    }

    /** 解析失败或为空时返回空列表，绝不抛异常（hook 进程里要稳）。 */
    static List<String[]> parse(String text) {
        List<String[]> out = new ArrayList<>();
        if (text == null) return out;
        String t = text.trim();
        if (t.isEmpty()) return out;
        try {
            if (t.charAt(0) == '[' || t.charAt(0) == '{') {
                parseJson(t, out);
            } else {
                parseCompact(t, out);
            }
        } catch (RuntimeException e) {
            // 容错：解析到哪算哪，已成功的保留。
        }
        return out;
    }

    private static void parseCompact(String text, List<String[]> out) {
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.charAt(0) == '#') continue;
            String[] parts = line.split("\\|");
            if (parts.length < 3) continue;
            String config = parts[0].trim();
            String field = parts[1].trim();
            if (config.isEmpty() || field.isEmpty()) continue;
            List<String> row = new ArrayList<>();
            row.add(config);
            row.add(field);
            for (String g : parts[2].split(",")) {
                int dot = g.lastIndexOf('.');
                if (dot <= 0 || dot == g.length() - 1) continue;
                row.add(g.substring(0, dot).trim());
                row.add(g.substring(dot + 1).trim());
            }
            if (row.size() >= 4) out.add(row.toArray(new String[0]));
        }
    }

    // ---- 最小 JSON 解析（只认本模块的签名结构）----

    private static void parseJson(String text, List<String[]> out) {
        J j = new J(text);
        j.ws();
        if (j.peek() == '[') {
            j.next();
            j.ws();
            if (j.peek() == ']') { j.next(); return; }
            while (true) {
                parseObject(j, out);
                j.ws();
                char c = j.next();
                if (c == ']') break;
                if (c != ',') throw new RuntimeException("expected , or ]");
                j.ws();
            }
        } else {
            parseObject(j, out);
        }
    }

    private static void parseObject(J j, List<String[]> out) {
        j.ws();
        if (j.next() != '{') throw new RuntimeException("expected {");
        String config = null, field = null;
        List<String> getters = new ArrayList<>();
        j.ws();
        if (j.peek() == '}') { j.next(); return; }
        while (true) {
            j.ws();
            String key = j.string();
            j.ws();
            if (j.next() != ':') throw new RuntimeException("expected :");
            j.ws();
            if (j.peek() == '[') {
                for (String s : j.stringArray()) {
                    int dot = s.lastIndexOf('.');
                    if (dot > 0 && dot < s.length() - 1) {
                        getters.add(s.substring(0, dot));
                        getters.add(s.substring(dot + 1));
                    }
                }
            } else {
                String val = j.string();
                if ("config".equals(key)) config = val;
                else if ("field".equals(key)) field = val;
                // 其他键（如 maps）忽略
            }
            j.ws();
            char c = j.next();
            if (c == '}') break;
            if (c != ',') throw new RuntimeException("expected , or }");
        }
        if (config != null && !config.isEmpty() && field != null && !field.isEmpty()
                && !getters.isEmpty()) {
            List<String> row = new ArrayList<>();
            row.add(config);
            row.add(field);
            row.addAll(getters);
            out.add(row.toArray(new String[0]));
        }
    }

    /** 极简字符串/数组游标。 */
    private static final class J {
        private final String s;
        private int i;

        J(String s) { this.s = s; }

        void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

        char peek() { return i < s.length() ? s.charAt(i) : '\0'; }

        char next() {
            if (i >= s.length()) throw new RuntimeException("eof");
            return s.charAt(i++);
        }

        String string() {
            ws();
            if (next() != '"') throw new RuntimeException("expected string");
            StringBuilder b = new StringBuilder();
            while (true) {
                char c = next();
                if (c == '"') break;
                if (c == '\\') {
                    char e = next();
                    switch (e) {
                        case 'n': b.append('\n'); break;
                        case 't': b.append('\t'); break;
                        case 'r': b.append('\r'); break;
                        default: b.append(e);
                    }
                } else {
                    b.append(c);
                }
            }
            return b.toString();
        }

        List<String> stringArray() {
            List<String> list = new ArrayList<>();
            ws();
            if (next() != '[') throw new RuntimeException("expected [");
            ws();
            if (peek() == ']') { next(); return list; }
            while (true) {
                list.add(string());
                ws();
                char c = next();
                if (c == ']') break;
                if (c != ',') throw new RuntimeException("expected , or ]");
            }
            return list;
        }
    }
}
