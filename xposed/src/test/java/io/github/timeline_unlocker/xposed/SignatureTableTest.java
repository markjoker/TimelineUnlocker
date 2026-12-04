package io.github.timeline_unlocker.xposed;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

public class SignatureTableTest {

    @Test
    public void emptyOrNullYieldsNothing() {
        assertTrue(SignatureTable.parse(null).isEmpty());
        assertTrue(SignatureTable.parse("").isEmpty());
        assertTrue(SignatureTable.parse("   \n  ").isEmpty());
    }

    @Test
    public void compactSingleLine() {
        List<String[]> r = SignatureTable.parse("cgcg|J|aywq.L,nbs.c");
        assertEquals(1, r.size());
        assertArrayEquals(new String[]{"cgcg", "J", "aywq", "L", "nbs", "c"}, r.get(0));
    }

    @Test
    public void compactMultiLineWithCommentsAndBlanks() {
        String text = "# 26.47\n cgcg | J | aywq.L , nbs.c \n\n# next\nabcd|X|ee.f";
        List<String[]> r = SignatureTable.parse(text);
        assertEquals(2, r.size());
        assertArrayEquals(new String[]{"cgcg", "J", "aywq", "L", "nbs", "c"}, r.get(0));
        assertArrayEquals(new String[]{"abcd", "X", "ee", "f"}, r.get(1));
    }

    @Test
    public void compactSkipsIncompleteLines() {
        // 缺 getter、getter 无点号的都跳过该行
        assertTrue(SignatureTable.parse("cgcg|J").isEmpty());
        assertTrue(SignatureTable.parse("cgcg|J|nodot").isEmpty());
        assertTrue(SignatureTable.parse("|J|a.b").isEmpty());
    }

    @Test
    public void jsonArray() {
        String json = "[{\"maps\":\"26.47.00\",\"config\":\"cgcg\",\"field\":\"J\","
                + "\"getters\":[\"aywq.L\",\"nbs.c\"]}]";
        List<String[]> r = SignatureTable.parse(json);
        assertEquals(1, r.size());
        assertArrayEquals(new String[]{"cgcg", "J", "aywq", "L", "nbs", "c"}, r.get(0));
    }

    @Test
    public void jsonArrayMultipleObjects() {
        String json = "[\n"
                + " {\"config\":\"cgcg\",\"field\":\"J\",\"getters\":[\"aywq.L\"]},\n"
                + " {\"config\":\"xx\",\"field\":\"Y\",\"getters\":[\"p.q\",\"r.s\"]}\n"
                + "]";
        List<String[]> r = SignatureTable.parse(json);
        assertEquals(2, r.size());
        assertArrayEquals(new String[]{"cgcg", "J", "aywq", "L"}, r.get(0));
        assertArrayEquals(new String[]{"xx", "Y", "p", "q", "r", "s"}, r.get(1));
    }

    @Test
    public void jsonSingleObject() {
        String json = "{\"config\":\"cgcg\",\"field\":\"J\",\"getters\":[\"aywq.L\"]}";
        List<String[]> r = SignatureTable.parse(json);
        assertEquals(1, r.size());
        assertArrayEquals(new String[]{"cgcg", "J", "aywq", "L"}, r.get(0));
    }

    @Test
    public void malformedJsonKeepsWhatParsed() {
        // 第一条完整，第二条被截断：至少不抛异常，且不产生半条
        String json = "[{\"config\":\"cgcg\",\"field\":\"J\",\"getters\":[\"aywq.L\"]},{\"config\":";
        List<String[]> r = SignatureTable.parse(json);
        assertEquals(1, r.size());
        assertArrayEquals(new String[]{"cgcg", "J", "aywq", "L"}, r.get(0));
    }

    @Test
    public void jsonObjectMissingGettersSkipped() {
        String json = "[{\"config\":\"cgcg\",\"field\":\"J\"}]";
        assertTrue(SignatureTable.parse(json).isEmpty());
    }
}
