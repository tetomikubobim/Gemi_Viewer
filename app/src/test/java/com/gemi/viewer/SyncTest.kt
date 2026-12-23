package com.gemi.viewer

import com.gemi.viewer.book.Epub
import com.gemi.viewer.book.sharpenRow
import com.gemi.viewer.data.Authors
import com.gemi.viewer.data.Mark
import com.gemi.viewer.data.Progress
import com.gemi.viewer.data.Sync
import com.gemi.viewer.storage.Item
import com.gemi.viewer.storage.LocalBackend
import com.gemi.viewer.ui.byState
import com.gemi.viewer.ui.readState
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SyncTest {
    @Test fun sameBookOnEveryDevice() {
        val phone = Item("/storage/emulated/0/만화/[홍] 바다 1.zip", "[홍] 바다 1.zip", false, 1000, 5)
        assertEquals(Sync.key(phone), Sync.key(phone.copy(uri = "dav://7/x/[홍] 바다 1.zip", time = 99)))
        assertNotEquals("크기가 다르면 다른 책", Sync.key(phone), Sync.key(phone.copy(size = 1001)))
        val nfd = java.text.Normalizer.normalize(phone.name, java.text.Normalizer.Form.NFD)
        assertEquals("맥에서 풀어 쓴 한글도 같은 이름", Sync.key(phone), Sync.key(phone.copy(name = nfd)))
        val dir = Item("smb://1/공유/가/1권", "1권", true)
        assertNotEquals("윗폴더가 다르면 다른 책", Sync.key(dir), Sync.key(dir.copy(uri = "smb://1/공유/나/1권")))
        assertEquals("서버 번호는 기기마다 다르다", Sync.key(Item("dav://1/책", "책", true)), Sync.key(Item("dav://9/책", "책", true)))
    }

    @Test fun textForm() {
        val l = listOf(Mark("aa", 3, 10, 1700000000000), Mark("bb", 0, 1, 5))
        assertEquals(l, Sync.read(Sync.write(l)))
        assertEquals("깨진 줄은 버리고 나머지는 읽는다", l.take(1), Sync.read(Sync.write(l.take(1)) + "\ncc 1 2\ndd x 3 4\nee -1 3 4\n\nff 1"))
        assertEquals(emptyList<Mark>(), Sync.read("<html>로그인</html>")); assertEquals(emptyList<Mark>(), Sync.read(""))
        assertEquals(9, Sync.newest(listOf(Mark("a", 9, 10, 20), Mark("a", 1, 10, 10)))["a"]!!.page)
    }

    @Test fun twoDevices() {
        val d = Files.createTempDirectory("sync").toFile().path.replace('\\', '/')
        try {
            assertEquals(emptyList<Mark>(), Sync.pull(LocalBackend, d, "phone"))
            Sync.push(LocalBackend, d, "phone", listOf(Mark("a", 1, 9, 1))); Sync.push(LocalBackend, d, "tab", listOf(Mark("b", 2, 9, 2)))
            // 중간에 끊긴 흔적이 있어도 다시 쓸 수 있다
            File(d, "${Sync.DIR}/phone.tmp").writeText("쓰다 만 것")
            Sync.push(LocalBackend, d, "phone", listOf(Mark("a", 5, 9, 3)))
            assertEquals(listOf(Mark("a", 5, 9, 3)), Sync.pull(LocalBackend, d, "tab")); assertEquals(listOf(Mark("b", 2, 9, 2)), Sync.pull(LocalBackend, d, "phone"))
            assertEquals(setOf("phone.txt", "tab.txt"), File(d, Sync.DIR).list()!!.toSet())
        } finally { File(d).deleteRecursively() }
    }

    @Test fun readFilter() {
        fun item(u: String, dir: Boolean = false) = Item(u, u.substringAfterLast('/'), dir)
        fun p(u: String, page: Int, pages: Int) = u to Progress(item(u), page, pages, 1)
        assertEquals(1, readState(null)); assertEquals(3, readState(p("/a", 9, 10).second)); assertEquals("두 쪽 보기", 3, readState(p("/a", 8, 10).second)); assertEquals(2, readState(p("/a", 7, 10).second)); assertEquals(2, readState(p("/a", 0, 2).second))
        val pr = mapOf(p("/b.zip", 3, 10), p("/c.zip", 9, 10), p("/x/1.zip", 2, 10), p("/y/1.zip", 9, 10))
        val l = listOf(item("/x", true), item("/y", true), item("/a.zip"), item("/b.zip"), item("/c.zip"))
        fun f(n: Int) = byState(l, n, pr).map { it.uri }
        assertEquals(5, f(0).size); assertEquals(listOf("/x", "/y", "/a.zip"), f(1)); assertEquals(listOf("/x", "/b.zip"), f(2)); assertEquals(listOf("/y", "/c.zip"), f(3))
    }

    @Test fun favouritesFirst() {
        val g = mapOf("가" to listOf(1), "나" to listOf(1, 2, 3), "Kim" to listOf(1, 2)).entries
        assertEquals(listOf("가", "나", "Kim"), Authors.sort(g, true, true, setOf(Authors.key("가"))).map { it.key })
        assertEquals(listOf("Kim", "가", "나"), Authors.sort(g, false, false, setOf("kim")).map { it.key })
    }

    @Test fun epubText() {
        val body = "바다는 넓다 &amp; 깊다. ".repeat(60)
        val f = mapOf("META-INF/container.xml" to "<container><rootfiles><rootfile media-type='x' full-path='OEBPS/a.opf'/></rootfiles></container>",
            "OEBPS/a.opf" to "<package><manifest><item href='text/2.xhtml' id='two'/><item id=\"one\" href=\"text/1%20a.xhtml\"/></manifest><spine><opf:itemref idref='one'/><itemref idref='two' linear='yes'/></spine></package>",
            "OEBPS/text/1 a.xhtml" to "<html><head><title>빼기</title></head><body><h1>1장</h1>\n<p>첫\n줄<br/>둘째 줄&#33;</p><p>&nbsp;</p><p><ruby>海<rt>바다</rt></ruby></p></body></html>",
            "OEBPS/text/2.xhtml" to "<html><body><p>$body</p></body></html>")
        val t = Epub.text(f.keys, f::get)!!
        assertEquals(listOf("1장", "첫 줄", "둘째 줄!", "海", "", ""), t.take(6)); assertTrue(t[6].startsWith("바다는 넓다 & 깊다."))
        assertNull("그림이 많으면 만화", Epub.text(f.keys + List(20) { "i/$it.jpg" }, f::get)); assertNull(Epub.text(emptySet()) { null })
        assertEquals("a/c.html", Epub.resolve("a/b", "../c.html#x"))
    }

    @Test fun sharpen() {
        fun g(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        val flat = IntArray(5) { g(100) }; val out = IntArray(5)
        sharpenRow(flat, flat, flat, out, 144); assertArrayEquals("평평한 곳은 그대로", flat, out)
        val edge = intArrayOf(g(100), g(100), g(200), g(200), g(200)); sharpenRow(edge, edge, edge, out, 128)
        assertEquals(listOf(100, 50, 250, 200, 200).map(::g), out.toList())
    }
}
