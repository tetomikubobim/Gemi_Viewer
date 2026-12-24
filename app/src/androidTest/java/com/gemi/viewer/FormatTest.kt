package com.gemi.viewer

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Animatable
import android.graphics.drawable.BitmapDrawable
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.request.ErrorResult
import coil.request.ImageRequest
import com.awxkee.jxlcoder.JxlCoder
import com.gemi.viewer.book.*
import com.gemi.viewer.storage.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class FormatTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private val dir = File(ctx.cacheDir, "test-${System.nanoTime()}")

    @Before fun up() { dir.mkdirs() }
    @After fun down() { dir.deleteRecursively() }

    private fun item(f: File) = LocalBackend.stat(f.path)!!
    private fun load(b: OpenBook, i: Int) = runBlocking {
        val r = Images.loader.execute(ImageRequest.Builder(ctx).data(Page(b, i)).size(2160, 4096).allowHardware(false).build())
        (r as? ErrorResult)?.let { throw AssertionError(b.book.pages[i], it.throwable) }
        r.drawable!!
    }

    @Test fun everyFormatDecodes() {
        val names = assets.list("")!!.filter { it.startsWith("a") && '.' in it || it.startsWith("m.") || it == "g4.tif" }
        assertTrue("$names", names.size >= 13)
        names.forEach { n -> File(dir, n).writeBytes(assets.open(n).use { it.readBytes() }) }
        val src = android.graphics.BitmapFactory.decodeFile(File(dir, "a.png").path)
        File(dir, "a.jxl").writeBytes(JxlCoder.encode(src))
        val b = OpenBook(ctx, item(dir), Books.open(ctx, item(dir)))
        val bad = ArrayList<String>()
        b.book.pages.forEachIndexed { i, n ->
            try {
                val info = b.info(i)
                val d = load(b, i)
                if (n.startsWith("m.")) { if (!info.animated || d !is Animatable) bad += "$n: 움직이지 않음 ${d.javaClass.simpleName}" }
                else if (n != "g4.tif") {
                    val bmp: Bitmap = (d as BitmapDrawable).bitmap
                    val l = bmp.getPixel(bmp.width / 4, bmp.height / 2); val r = bmp.getPixel(bmp.width * 3 / 4, bmp.height / 2)
                    if (Color.red(l) < 180 || Color.blue(l) > 80 || Color.blue(r) < 180 || Color.red(r) > 80) bad += "$n: 색이 다름 %08x %08x".format(l, r)
                }
                // 표지도 만들어져야 한다
                val c = runBlocking { Images.loader.execute(ImageRequest.Builder(ctx).data(Cover(item(File(dir, n)))).build()) }
                if (c is ErrorResult) bad += "$n: 표지 ${c.throwable}"
            } catch (e: Throwable) { bad += "$n: $e ${e.cause ?: ""}" }
        }
        println("형식 ${b.book.pages}")
        b.close()
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun zipPagesAreNaturallySorted() {
        val f = File(dir, "[작가] 책.zip")
        val jpg = assets.open("a.jpg").use { it.readBytes() }
        ZipOutputStream(f.outputStream(), charset("EUC-KR")).use { z -> listOf("가/10.jpg", "가/2.jpg", "가/읽어보기.txt", "__MACOSX/1.jpg").forEach { z.putNextEntry(ZipEntry(it)); z.write(jpg); z.closeEntry() } }
        Books.open(ctx, item(f)).use { assertEquals(listOf("가/2.jpg", "가/10.jpg"), it.pages); assertArrayEquals(jpg, it.bytes(1)) }
    }

    /** 옛 방식 이름 옆에 유니코드 이름을 따로 적어 두는 압축 프로그램이 있다 */
    @Test fun zipUnicodeNames() {
        val f = File(dir, "u.zip")
        val names = listOf("テスト/1é.jpg", "テスト/2é.jpg")
        ZipOutputStream(f.outputStream(), charset("EUC-KR")).use { z -> names.forEachIndexed { i, n ->
            val old = "x/$i.jpg"; val u = n.toByteArray()
            val crc = java.util.zip.CRC32().apply { update(old.toByteArray()) }.value.toInt()
            val extra = java.nio.ByteBuffer.allocate(9 + u.size).order(java.nio.ByteOrder.LITTLE_ENDIAN).putShort(0x7075).putShort((5 + u.size).toShort()).put(1).putInt(crc).put(u).array()
            z.putNextEntry(ZipEntry(old).apply { this.extra = extra }); z.write(i); z.closeEntry()
        } }
        Books.open(ctx, item(f)).use { assertEquals(names, it.pages); assertArrayEquals(byteArrayOf(1), it.bytes(1)) }
    }

    @Test fun sevenZipTarAndPdf() {
        val jpg = assets.open("a.jpg").use { it.readBytes() }
        val z = File(dir, "a.7z")
        org.apache.commons.compress.archivers.sevenz.SevenZOutputFile(z).use { o -> listOf("10.jpg", "2.jpg").forEach { n ->
            o.putArchiveEntry(org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry().apply { name = n; size = jpg.size.toLong() }); o.write(jpg); o.closeArchiveEntry() } }
        val t = File(dir, "a.cbt")
        org.apache.commons.compress.archivers.tar.TarArchiveOutputStream(t.outputStream()).use { o -> listOf("10.jpg", "2.jpg").forEach { n ->
            o.putArchiveEntry(org.apache.commons.compress.archivers.tar.TarArchiveEntry(n).apply { size = jpg.size.toLong() }); o.write(jpg); o.closeArchiveEntry() } }
        for (f in listOf(z, t)) Books.open(ctx, item(f)).use { assertEquals(f.name, listOf("2.jpg", "10.jpg"), it.pages); assertArrayEquals(f.name, jpg, it.bytes(1)) }
        val p = File(dir, "a.pdf")
        android.graphics.pdf.PdfDocument().apply { repeat(3) { val pg = startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(300, 400, it + 1).create()); pg.canvas.drawColor(Color.RED); finishPage(pg) }; p.outputStream().use { writeTo(it) }; close() }
        val b = OpenBook(ctx, item(p), Books.open(ctx, item(p)))
        assertEquals(3, b.book.pages.size); assertEquals(300, b.info(1).w)
        assertEquals(Color.RED, (load(b, 1) as BitmapDrawable).bitmap.getPixel(50, 50)); b.close()
        for (f in listOf(z, t, p)) assertNotNull(f.name, Books.cover(ctx, item(f)))
    }

    /** rar*.rar 는 libarchive 의 시험 파일(BSD)에서 안의 확장자만 그림으로 바꾼 것이다 */
    @Test fun rarKinds() {
        for ((n, count) in listOf("rar5.rar" to 4, "rar5-solid.rar" to 4, "rar4.rar" to 2)) {
            val f = File(dir, n).apply { writeBytes(assets.open(n).use { it.readBytes() }) }
            Books.open(ctx, item(f)).use { b ->
                assertEquals(n, "PackedBook", b.javaClass.simpleName)
                assertEquals("$n ${b.pages}", count, b.pages.size)
                // 뒤쪽부터 읽어도 된다. 내용은 라이브러리가 CRC 로 확인한다
                for (i in b.pages.indices.reversed()) assertEquals(n, if (count == 4) 4096 else 20111, b.bytes(i).size)
            }
            assertNotNull(n, Books.cover(ctx, item(f)))
        }
    }

    /** 늦게 나오는 쪽을 기다리는 동안에도 다른 쪽은 바로 보여야 한다 */
    @Test fun slowPageDoesNotBlockOthers() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val b = OpenBook(ctx, item(dir), object : Book {
            override val pages = List(20) { "$it.jpg" }
            override fun bytes(i: Int): ByteArray { if (i == 1) gate.await(); return byteArrayOf(i.toByte()) }
        })
        val slow = Thread { b.bytes(1) }.apply { start() }
        Thread.sleep(200)
        val done = java.util.concurrent.CountDownLatch(1)
        Thread { for (i in 2..19) b.bytes(i); done.countDown() }.start()
        val ok = done.await(5, java.util.concurrent.TimeUnit.SECONDS)
        gate.countDown(); slow.join(); b.close()
        assertTrue(ok)
    }

    @Test fun wrongExtensionAndBrokenRar() {
        val jpg = assets.open("a.jpg").use { it.readBytes() }
        val z = File(dir, "zip.cbr")
        ZipOutputStream(z.outputStream()).use { it.putNextEntry(ZipEntry("1.jpg")); it.write(jpg); it.closeEntry() }
        Books.open(ctx, item(z)).use { assertArrayEquals(jpg, it.bytes(0)) }
        val all = assets.open("rar5.rar").use { it.readBytes() }
        val cut = File(dir, "cut.rar").apply { writeBytes(all.copyOf(all.size - 300)) }
        assertThrows(java.io.IOException::class.java) { Books.open(ctx, item(cut)).use { b -> b.pages.indices.forEach { b.bytes(it) }; if (b.pages.size < 4) throw java.io.IOException("잘림") } }
        val bad = File(dir, "bad.rar").apply { writeBytes(all.also { b -> for (i in 200..230) b[i] = 0 }) }
        assertThrows(java.io.IOException::class.java) { Books.open(ctx, item(bad)).use { b -> b.pages.indices.forEach { b.bytes(it) }; if (b.pages.size < 4) throw java.io.IOException("손상") } }
    }

    /** 큰 원격 RAR/7Z. 서버가 있을 때만 돈다: -e bigpack 주소:포트 */
    @Test fun bigRemotePackedOpensFast() {
        val at = InstrumentationRegistry.getArguments().getString("bigpack")
        Assume.assumeNotNull(at)
        fun stat() = java.net.URL("http://$at/stat").readText()
        val id = com.gemi.viewer.data.Db.save(Server(0, "dav", "big", at!!.substringBefore(':'), at.substringAfter(':').toInt()))
        val s = com.gemi.viewer.data.Db.server(id)!!
        fun log(m: String) = android.util.Log.i("BigPack", m)
        try {
            val t = System.nanoTime(); Vfs.of(s.uri).open("${s.uri}/big.rar").use { i -> val b = ByteArray(1 shl 18); while (i.read(b) >= 0) { /* 버림 */ } }
            log("예전 방식(전체 받기만) ${(System.nanoTime() - t) / 1000000}ms")
            for (n in listOf("big.rar", "big.7z", "solid.7z")) for (round in 1..2) {
                stat()
                val it = Item("${s.uri}/$n", n, false, 0, 0)
                val t0 = System.nanoTime()
                Books.open(ctx, it).use { b ->
                    val opened = System.nanoTime(); val first = b.bytes(0); val t1 = System.nanoTime(); val got = stat()
                    assertEquals(200, b.pages.size); assertEquals(1500004, first.size)
                    var worst = 0L
                    for (i in 1..5) { val a = System.nanoTime(); assertEquals(i, java.nio.ByteBuffer.wrap(b.bytes(i)).int); worst = maxOf(worst, System.nanoTime() - a) }
                    val a = System.nanoTime(); assertEquals(150, java.nio.ByteBuffer.wrap(b.bytes(150)).int)
                    log("$n ${round}번째: 열기 ${(opened - t0) / 1000000}ms, 첫 장까지 ${(t1 - t0) / 1000000}ms ($got), 다음 장 최대 ${worst / 1000000}ms, 150장으로 건너뛰기 ${(System.nanoTime() - a) / 1000000}ms")
                }
            }
        } finally { com.gemi.viewer.data.Db.deleteServer(s); Vfs.forget(s); Books.cacheDir(ctx).deleteRecursively() }
    }

    /** 큰 원격 ZIP 을 여는 데 걸리는 시간과 받은 양. 서버가 있을 때만 돈다: -e bigzip 주소:포트 */
    @Test fun bigRemoteZipOpensFast() {
        val at = InstrumentationRegistry.getArguments().getString("bigzip")
        Assume.assumeNotNull(at)
        fun stat() = java.net.URL("http://$at/stat").readText()
        val id = com.gemi.viewer.data.Db.save(Server(0, "dav", "big", at!!.substringBefore(':'), at.substringAfter(':').toInt()))
        val s = com.gemi.viewer.data.Db.server(id)!!
        try {
            repeat(3) {
                stat()
                val t0 = System.nanoTime()
                Books.open(ctx, Item("${s.uri}/big.zip", "big.zip", false, 0, 0)).use { b ->
                    val opened = System.nanoTime()
                    val first = b.bytes(0)
                    val t1 = System.nanoTime()
                    val got = stat()
                    android.util.Log.i("BigZip", "열기 ${(opened - t0) / 1000000}ms, 첫 장까지 ${(t1 - t0) / 1000000}ms, 요청·바이트 $got")
                    assertEquals(200, b.pages.size)
                    assertEquals(1500004, first.size)
                    for (i in listOf(0, 1, 100, 199)) b.bytes(i).let { d -> assertEquals(1500004, d.size); assertEquals(i, java.nio.ByteBuffer.wrap(d).int) }
                }
            }
        } finally { com.gemi.viewer.data.Db.deleteServer(s); Vfs.forget(s) }
    }

    /** PC 의 시험 서버가 있을 때만 돈다: -e dav 포트 */
    @Test fun webDavFileOperations() {
        val port = InstrumentationRegistry.getArguments().getString("dav")?.toInt()
        org.junit.Assume.assumeTrue(port != null)
        val d = DavBackend(Server(1, "dav", "t", "127.0.0.1", port!!, "/dav", user = "test", password = "test1"))
        val top = "dav://1/시험 #1 100%"
        d.mkdir(top)
        val data = ByteArray(700_000) { (it * 31).toByte() }
        d.create("$top/가 나+[1].bin").use { it.write(data) }
        assertThrows(StorageException::class.java) { d.create("$top/가 나+[1].bin").use { it.write(1) } }
        val f = d.list(top).single(); assertEquals("가 나+[1].bin", f.name); assertEquals(data.size.toLong(), f.size)
        assertArrayEquals(data, d.open(f.uri).use { it.readBytes() })
        d.channel(f.uri).use { c -> c.position(300_000); val b = java.nio.ByteBuffer.allocate(1000); while (b.hasRemaining() && c.read(b) > 0) {}; assertArrayEquals(data.copyOfRange(300_000, 301_000), b.array()) }
        d.rename(f, "$top/b.bin"); assertEquals(listOf("b.bin"), d.list(top).map { it.name }); assertNull(d.stat(f.uri))
        d.create("$top/c.bin").use { it.write(5) }
        assertThrows(StorageException::class.java) { d.rename(d.stat("$top/b.bin")!!, "$top/c.bin") }
        d.delete(d.stat(top)!!); assertNull(d.stat(top))
    }

    @Test fun moveCopyNeverOverwrites() {
        val a = File(dir, "a").apply { mkdir() }; val b = File(dir, "b").apply { mkdir() }
        File(a, "x.txt").writeText("new"); File(b, "x.txt").writeText("old")
        FileJob({ false }) { _, _ -> }.run(listOf(item(File(a, "x.txt"))), b.path, true)
        assertEquals("old", File(b, "x.txt").readText()); assertEquals("new", File(b, "x (2).txt").readText()); assertFalse(File(a, "x.txt").exists())
        assertThrows(StorageException::class.java) { FileJob({ false }) { _, _ -> }.run(listOf(item(b)), File(b, "in").apply { mkdir() }.path, true) }
        FileJob({ false }) { _, _ -> }.run(listOf(item(b)), a.path, false)
        assertEquals("old", File(a, "b/x.txt").readText()); assertTrue(b.exists())
    }
}
