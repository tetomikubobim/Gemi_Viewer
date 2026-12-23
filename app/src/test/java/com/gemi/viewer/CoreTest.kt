package com.gemi.viewer

import com.gemi.viewer.data.Authors
import com.gemi.viewer.storage.BlockChannel
import com.gemi.viewer.storage.Paths
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class CoreTest {
    private fun a(s: String) = Authors.parse(s)?.names
    private fun sure(s: String) = Authors.parse(s)?.sure

    @Test fun brackets() {
        assertEquals(listOf("홍길동"), a("[홍길동] 여행기 1권.zip"))
        assertEquals(listOf("Artist"), a("(C99) [Circle (Artist)] Title [Digital].cbz"))
        assertEquals(listOf("A", "B"), a("[Circle (A, B)] Title.zip"))
        assertEquals(listOf("작가"), a("[Digital] [작가] 제목"))
        assertEquals(listOf("작가"), a("【작가】제목.pdf"))
        assertNull(a("[RJ01064944] [1080p].zip"))
        assertNull(a("그냥 제목.zip"))
        assertEquals(true, sure("[홍길동] 여행기.zip"))
    }

    @Test fun weakPatterns() {
        assertEquals(listOf("김작가"), a("바다 이야기_김작가.zip")); assertEquals(false, sure("바다 이야기_김작가.zip"))
        assertEquals(listOf("김작가"), a("김작가 - 바다 이야기.zip"))
        assertNull(a("폰트_220929"))
    }

    @Test fun grouping() {
        val files = listOf("d/[Kim] 하나.zip", "d/둘_kim.zip", "d/셋_한번만.zip", "[Lee] 모음/01.zip", "d/넷_박.최.zip", "d/다섯_박.최.zip")
        val g = Authors.group(files, { it.substringAfterLast('/') }, { it.substringBeforeLast('/') })
        assertEquals(setOf("Kim", "Lee", "박.최"), g.keys)
        assertEquals(2, g["Kim"]!!.size)
    }

    @Test fun naturalOrder() {
        assertEquals(listOf("1화", "2화", "10화", "010화b"), listOf("10화", "010화b", "2화", "1화").sortedWith(com.gemi.viewer.data.Natural))
    }

    @Test fun spreads() {
        val f = { n: Int, d: Boolean, c: Boolean -> com.gemi.viewer.ui.spreads(n, d, c) }
        assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3, 4)), f(5, true, true))
        assertEquals(listOf(listOf(0, 1), listOf(2)), f(3, true, false))
        assertEquals(3, f(3, false, true).size); assertEquals(emptyList<List<Int>>(), f(0, true, true))
    }

    @Test fun authorOrder() {
        val files = listOf("[나무] 2권.zip", "제목만.zip", "[Kim] b.zip", "[나무] 10권.zip", "[가람, 나무] 합동.zip", "[KIM] a.zip")
        val n = files.zip(Authors.names(files, { it }, { null })).toMap()
        assertEquals("대소문자가 달라도 같은 작가", n["[Kim] b.zip"], n["[KIM] a.zip"])
        fun sorted(desc: Boolean) = files.sortedWith(Authors.order({ n[it]!!.firstOrNull() }, { it }, desc))
        val kim = listOf("[KIM] a.zip", "[Kim] b.zip"); val tree = listOf("[나무] 2권.zip", "[나무] 10권.zip")
        assertEquals(kim + "[가람, 나무] 합동.zip" + tree + "제목만.zip", sorted(false))
        assertEquals("거꾸로 해도 권 순서와 작가 없는 책의 자리는 그대로", tree + "[가람, 나무] 합동.zip" + kim + "제목만.zip", sorted(true))
        val g = Authors.group(files, { it }, { null }).entries
        fun names(count: Boolean, desc: Boolean) = Authors.sort(g, count, desc).map { it.key to it.value.size }
        assertEquals(listOf("나무" to 3, "Kim" to 2, "가람" to 1), names(true, true)); assertEquals(listOf("가람" to 1, "Kim" to 2, "나무" to 3), names(true, false))
        assertEquals(listOf("Kim", "가람", "나무"), names(false, false).map { it.first }); assertEquals(listOf("나무", "가람", "Kim"), names(false, true).map { it.first })
    }

    @Test fun volumes() {
        val v = { s: String -> com.gemi.viewer.ui.volumeOf(s) }
        assertEquals("/storage/emulated/0", v("/storage/emulated/0/Download")); assertEquals("/storage/12AB-34CD", v("/storage/12AB-34CD/책/1권"))
        assertEquals("dav://2", v("dav://2/a/b"))
    }

    @Test fun paths() {
        assertNull(Paths.parent("smb://3")); assertEquals("smb://3", Paths.parent("smb://3/C$"))
        assertEquals("/", Paths.parent("/sdcard")); assertNull(Paths.parent("/"))
        assertTrue(Paths.isInside("/a/b", "/a")); assertFalse(Paths.isInside("/ab", "/a"))
        assertEquals("a (3).zip", Paths.unique("a.zip", setOf("A.zip", "a (2).zip")))
        assertFalse(Paths.validName("../x"))
    }

    @Test fun blockChannel() {
        val data = ByteArray(1000) { (it * 7).toByte() }
        var reads = 0
        val c = BlockChannel(1000, { p, b -> reads++; data.copyInto(b, 0, p.toInt(), p.toInt() + b.size); b.size }, {}, 64, 4)
        val buf = ByteBuffer.allocate(300); c.position(50); assertEquals(300, c.read(buf))
        assertArrayEquals(data.copyOfRange(50, 350), buf.array())
        val before = reads; c.position(300); c.read(ByteBuffer.allocate(10)); assertEquals(before, reads)
        c.position(990); assertEquals(10, c.read(ByteBuffer.allocate(50))); assertEquals(-1, c.read(ByteBuffer.allocate(1)))
    }
}
