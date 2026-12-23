package com.gemi.viewer

import android.view.KeyEvent
import com.gemi.viewer.data.*
import com.gemi.viewer.ui.plain
import com.gemi.viewer.ui.tone
import org.junit.Assert.*
import org.junit.Test

class ControlsTest {
    /** 어디를 눌러도 반드시 한 칸에 들어가고, 어느 칸이든 누를 수 있어야 한다 */
    @Test fun everyPointHasZone() {
        Touch.layouts.forEachIndexed { n, zones ->
            val seen = HashSet<Int>()
            for (x in 0..100) for (y in 0..100) { val i = Touch.hit(n, x / 100f, y / 100f); assertTrue("배치 ${n + 1} $x,$y", i >= 0); seen += i }
            assertEquals("배치 ${n + 1}", zones.indices.toSet(), seen)
            for (g in 0..2) zones.indices.forEach { Touch.default(n, g, it, false) }
        }
        assertEquals(11, Touch.layouts[0].size)
        assertTrue(Touch.hit(0, -5f, 9f) >= 0)
    }

    @Test fun defaultsMatchWhatPeopleExpect() {
        fun at(l: Int, x: Float, y: Float) = Touch.default(l, Touch.TAP, Touch.hit(l, x, y), false)
        assertEquals(Act.NEXT_BOOK, at(0, .9f, .1f)); assertEquals(Act.NEXT, at(0, .9f, .5f)); assertEquals(Act.FWD10, at(0, .9f, .9f))
        assertEquals(Act.PREV_BOOK, at(0, .1f, .1f)); assertEquals(Act.PREV, at(0, .1f, .5f)); assertEquals(Act.BACK10, at(0, .1f, .9f))
        // 어느 배치든 가운데는 메뉴여야 설정으로 돌아갈 수 있다
        Touch.layouts.indices.forEach { assertEquals(Act.MENU, at(it, .5f, .5f)) }
        assertEquals(Act.PREV, at(5, .5f, .1f)); assertEquals(Act.NEXT, at(5, .5f, .9f))
    }

    @Test fun savedMapSurvivesJunk() {
        val s = Saved.put(Saved.put("", "p1.0.3", Act.NEXT_BOOK), "p1.0.3", Act.FWD5)
        assertEquals("p1.0.3=FWD5", s); assertEquals(mapOf("a" to "b"), Saved.parse("a=b;;x;=;c=d=e".replace(";=;", ";")))
        assertNull(Act.of("없는동작"))
    }

    private val log = ArrayList<String>()
    private fun pad(take: Boolean = true) = Pad { c, r -> log += "$c${if (r) "r" else ""}"; take }

    @Test fun triggerSentAsKeyAndAxisFiresOnce() {
        val p = pad(); val l2 = KeyEvent.KEYCODE_BUTTON_L2
        assertTrue(p.key(l2, true, false)); p.axis(.9f, null, l2); p.axis(0f, null, l2); p.key(l2, false, false)
        assertEquals(listOf("$l2"), log)
        p.axis(.9f, null, l2); p.key(l2, true, false); p.key(l2, false, false); p.axis(.7f, null, l2); p.axis(0f, null, l2)
        assertEquals(listOf("$l2", "$l2"), log)
    }

    @Test fun stickHasHysteresisAndRepeats() {
        val p = pad()
        for (v in listOf(.3f, .55f, .65f, .5f, .65f, .9f)) p.axis(v, Keys.LS_LEFT, Keys.LS_RIGHT)
        assertEquals(listOf("${Keys.LS_RIGHT}"), log)
        p.repeatAxes(); assertEquals("${Keys.LS_RIGHT}r", log.last())
        p.axis(-1f, Keys.LS_LEFT, Keys.LS_RIGHT); assertEquals("${Keys.LS_LEFT}", log.last()); assertTrue(p.tilted)
        p.axis(0f, Keys.LS_LEFT, Keys.LS_RIGHT); assertFalse(p.tilted)
        val n = log.size; p.repeatAxes(); assertEquals(n, log.size)
    }

    @Test fun unhandledKeysGoToSystem() {
        val p = pad(false)
        assertFalse(p.key(96, true, false)); assertFalse(p.key(96, true, true)); assertFalse(p.key(96, false, false))
    }

    @Test fun functionTakesAnyNumberOfKeys() {
        val r1 = KeyEvent.KEYCODE_BUTTON_R1; val f1 = KeyEvent.KEYCODE_F1; val odd = Keys.SCAN + 77
        assertTrue(KeyEvent.KEYCODE_PAGE_DOWN in Keys.of(Act.NEXT, "")); assertEquals(emptyList<Int>(), Keys.of(Act.SHARE, ""))
        var s = Keys.bind(f1, Act.SHARE, ""); s = Keys.bind(odd, Act.SHARE, s); s = Keys.bind(r1, Act.SHARE, s)
        assertEquals(setOf(f1, odd, r1), Keys.of(Act.SHARE, s).toSet())
        assertFalse("다른 기능에서 옮겨와야", r1 in Keys.of(Act.FWD10, s))
        s = Keys.unbind(f1, s); s = Keys.unbind(r1, s)
        assertEquals(listOf(odd), Keys.of(Act.SHARE, s)); assertEquals("기본 키를 해제하면 꺼진 채로", Act.NONE, Keys.act(r1, s)); assertNull(Keys.act(f1, s))
        s = Keys.bind(r1, Act.FWD10, s); assertTrue(r1 in Keys.of(Act.FWD10, s))
        val left = KeyEvent.KEYCODE_DPAD_LEFT
        assertEquals(Act.NEXT, Keys.act(left, true, "")); assertEquals(Act.PREV, Keys.act(left, false, ""))
        for (a in listOf(Act.PREV, Act.SHARE)) assertEquals("직접 연결한 키는 읽는 방향과 상관없이 그대로", a, Keys.act(left, true, Keys.bind(left, a, "")))
        assertEquals("버튼 #77", Keys.name(odd))
    }

    @Test fun versions() {
        assertTrue(Update.newer("0.4.1", "0.4.0")); assertTrue(Update.newer("v0.10.0", "0.9.9")); assertTrue(Update.newer("1.0", "0.9.9"))
        assertFalse(Update.newer("0.4.0", "0.4.0")); assertFalse(Update.newer("0.4", "0.4.0")); assertFalse(Update.newer("0.3.9", "0.4.0"))
    }

    @Test fun notesAndTone() {
        assertEquals("새 기능\n\n· 오류 로그: a.apk", plain("## 새 기능\n\n- **오류 로그**: `a.apk`\n\nSHA-256: `00`"))
        val id = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        assertArrayEquals(id, tone(id, 0, 0), .001f)
        // 대비를 올려도 중간 회색은 그대로
        tone(id, 50, 0).let { assertEquals(127.5f, it[0] * 127.5f + it[4], .01f); assertEquals(1f, it[18], 0f) }
    }
}
