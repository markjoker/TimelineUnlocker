package io.github.timeline_unlocker.xposed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

/**
 * README 里的「内置支持的 Google 地图版本」表必须和 timeline_signatures.json 一致。
 * 改了 JSON 却没刷新 README 时这里会失败，修复：python3 scripts/signatures_doc.py sync
 */
public class SignatureDocsTest {
    private static final String START = "<!-- signatures:start -->";
    private static final String END = "<!-- signatures:end -->";
    private static final Pattern ROW = Pattern.compile("(?m)^\\| (?!:---)(?!Google )([^|]+?) \\| `(.+)` \\|$");

    @Test
    public void readmeTablesMatchBuiltInJson() throws IOException {
        String json = readResource();
        List<String> versions = new ArrayList<>();
        Matcher m = Pattern.compile("\"maps\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        while (m.find()) versions.add(m.group(1));
        String[][] table = TimelineEntryTarget.load(
                TimelineEntryTarget.class.getResourceAsStream(TimelineEntryTarget.SIGNATURES_RESOURCE));
        assertEquals("every JSON entry needs a \"maps\" version", table.length, versions.size());

        for (String name : new String[]{"README.md", "README.en.md"}) {
            String block = block(name);
            Matcher rows = ROW.matcher(block);
            int count = 0;
            while (rows.find()) count++;
            assertEquals(name + ": row count differs from JSON; run scripts/signatures_doc.py sync",
                    table.length, count);
            for (int i = 0; i < table.length; i++) {
                String row = "| " + versions.get(i) + " | `" + compactEscaped(table[i]) + "` |";
                assertTrue(name + " is missing or has a stale row: " + row
                        + "; run scripts/signatures_doc.py sync", block.contains(row));
            }
        }
    }

    /** 和 signatures_doc.py 的 compact() 相同，再把 | 转义成 \|。 */
    private static String compactEscaped(String[] sig) {
        StringBuilder getters = new StringBuilder();
        for (int i = 2; i + 1 < sig.length; i += 2) {
            if (getters.length() > 0) getters.append(',');
            getters.append(sig[i]).append('.').append(sig[i + 1]);
        }
        return (sig[0] + "|" + sig[1] + "|" + getters).replace("|", "\\|");
    }

    private static String block(String name) throws IOException {
        String text = new String(Files.readAllBytes(findReadme(name)), StandardCharsets.UTF_8);
        int s = text.indexOf(START);
        int e = text.indexOf(END);
        assertTrue(name + ": missing " + START + " / " + END + " markers", s >= 0 && e > s);
        return text.substring(s + START.length(), e);
    }

    /** Gradle 的测试工作目录是 xposed/，IDE 里可能是仓库根目录，两处都找。 */
    private static Path findReadme(String name) {
        for (Path p : new Path[]{Paths.get("..", name), Paths.get(name)}) {
            if (Files.isRegularFile(p) && Files.isRegularFile(p.resolveSibling("settings.gradle.kts"))) {
                return p;
            }
        }
        throw new AssertionError("cannot find " + name + " from " + Paths.get("").toAbsolutePath());
    }

    private static String readResource() throws IOException {
        try (InputStream in = TimelineEntryTarget.class.getResourceAsStream(
                TimelineEntryTarget.SIGNATURES_RESOURCE)) {
            assertNotNull(in);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
