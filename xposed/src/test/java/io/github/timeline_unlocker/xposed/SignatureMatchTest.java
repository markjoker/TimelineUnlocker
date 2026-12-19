package io.github.timeline_unlocker.xposed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

public class SignatureMatchTest {
    // 模拟当前安装的 Maps：配置类 cfg（开关 J），getter 类 get.L
    static final class Config {
        boolean J;
    }

    static final class Getter {
        Config L() {
            return new Config();
        }
    }

    private static final String[][] BUILT_IN_OK = {
            {"old", "J", "oldGet", "L"},
            {"cfg", "J", "get", "L"},
    };
    private static final String[][] BUILT_IN_STALE = {
            {"old", "J", "oldGet", "L"},
    };

    private static TimelineEntryTarget.ClassLookup maps() {
        Map<String, Class<?>> classes = new HashMap<>();
        classes.put("cfg", Config.class);
        classes.put("get", Getter.class);
        return classes::get;
    }

    @Test
    public void builtInMatchesWhenNoUserSignature() {
        SignatureMatch m = SignatureMatch.evaluate(maps(), "", BUILT_IN_OK);
        assertEquals(0, m.userCount);
        assertNull(m.userMatch);
        assertEquals("cfg.J", m.builtInMatch);
        assertEquals("cfg.J", m.effective());
    }

    @Test
    public void matchingUserSignatureWins() {
        SignatureMatch m = SignatureMatch.evaluate(maps(), "cfg|J|get.L", BUILT_IN_STALE);
        assertEquals(1, m.userCount);
        assertEquals("cfg.J", m.userMatch);
        assertNull(m.builtInMatch);
        assertEquals("cfg.J", m.effective());
    }

    @Test
    public void staleUserSignatureFallsBackToBuiltIn() {
        SignatureMatch m = SignatureMatch.evaluate(maps(), "old|J|oldGet.L", BUILT_IN_OK);
        assertEquals(1, m.userCount);
        assertNull(m.userMatch);
        assertEquals("cfg.J", m.effective());
    }

    @Test
    public void nothingMatches() {
        SignatureMatch m = SignatureMatch.evaluate(maps(), "old|J|oldGet.L", BUILT_IN_STALE);
        assertNull(m.effective());
    }

    @Test
    public void classLoaderLookupFindsWithoutInitializingAndReturnsNullWhenMissing() {
        TimelineEntryTarget.ClassLookup lookup =
                TimelineEntryTarget.ClassLookup.of(getClass().getClassLoader());
        assertEquals(Config.class, lookup.find(Config.class.getName()));
        assertNull(lookup.find("does.not.Exist"));
    }

    @Test
    public void linkageErrorSkipsOnlyThatSignature() {
        TimelineEntryTarget.ClassLookup broken = name -> {
            if ("bad".equals(name)) throw new NoClassDefFoundError(name);
            return maps().find(name);
        };
        String[][] sigs = {{"bad", "J", "get", "L"}, {"cfg", "J", "get", "L"}};
        SignatureMatch m = SignatureMatch.evaluate(broken, "", sigs);
        assertEquals("cfg.J", m.builtInMatch);
    }
}
