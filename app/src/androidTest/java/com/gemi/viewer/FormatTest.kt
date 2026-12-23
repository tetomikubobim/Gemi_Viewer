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
