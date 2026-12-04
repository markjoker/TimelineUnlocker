package io.github.timeline_unlocker.xposed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

public class TimelineEntryTargetTest {

    // 模拟 Maps 的混淆类
    static final class Config {
        boolean J;
        int notBool;
        static boolean S;
    }

    static final class Getter {
        Config L() {
            return new Config();
        }

        Config withArg(int x) {
            return new Config();
        }

        Object wrongType() {
            return new Config();
        }
    }

    private static TimelineEntryTarget.ClassLookup lookup() {
        Map<String, Class<?>> classes = new HashMap<>();
        classes.put("cfg", Config.class);
        classes.put("get", Getter.class);
        return classes::get;
    }

    private static TimelineEntryTarget resolve(String... sig) {
        return TimelineEntryTarget.resolve(lookup(), new String[][]{sig});
    }

    @Test
    public void resolvesMatchingSignatureAndForcesFlag() throws Exception {
        TimelineEntryTarget t = resolve("cfg", "J", "get", "L", "missing", "x");
        assertNotNull(t);
        assertEquals("cfg.J", t.signature);
        assertEquals(1, t.getters.size());

        Config c = new Config();
        assertTrue(t.forceOn(c));
        assertTrue(c.J);
        assertFalse(t.forceOn("not a config"));
        assertFalse(t.forceOn(null));
    }

    @Test
    public void rejectsMissingClassOrWrongFieldType() {
        assertNull(resolve("nope", "J", "get", "L"));
        assertNull(resolve("cfg", "missing", "get", "L"));
        assertNull(resolve("cfg", "notBool", "get", "L"));
        assertNull(resolve("cfg", "S", "get", "L"));
    }

    @Test
    public void rejectsGettersWithArgsOrWrongReturnType() {
        assertNull(resolve("cfg", "J", "get", "withArg"));
        assertNull(resolve("cfg", "J", "get", "wrongType"));
        assertNull(resolve("cfg", "J", "missing", "L"));
    }

    @Test
    public void picksFirstFullyMatchingSignature() {
        TimelineEntryTarget t = TimelineEntryTarget.resolve(lookup(), new String[][]{
                {"nope", "J", "get", "L"},
                {"cfg", "J", "get", "L"},
        });
        assertNotNull(t);
        assertEquals("cfg.J", t.signature);
    }

    @Test
    public void rejectsMalformedSignature() {
        assertNull(resolve("cfg", "J"));
        assertNull(resolve("cfg", "J", "get"));
    }
}
