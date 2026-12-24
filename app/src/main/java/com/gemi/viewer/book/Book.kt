package com.gemi.viewer.book

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import com.gemi.viewer.data.Natural
import com.gemi.viewer.storage.Item
import com.gemi.viewer.storage.Kind
import com.gemi.viewer.storage.Paths
import com.gemi.viewer.storage.StorageException
import com.gemi.viewer.storage.Vfs
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import org.apache.commons.compress.archivers.zip.UnicodePathExtraField
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.zip.CRC32

/** 페이지 묶음. bytes 또는 render 중 하나로 페이지를 얻는다. */
interface Book : Closeable {
    val pages: List<String>
    fun bytes(i: Int): ByteArray
    fun render(i: Int, width: Int): Bitmap? = null
    /** 디코딩 없이 알 수 있을 때만 크기를 돌려준다 */
    fun size(i: Int): Pair<Int, Int>? = null
    override fun close() {}
}

object Books {
    internal fun isPage(path: String): Boolean {
        val n = path.substringAfterLast('/')
        return !n.startsWith(".") && "__MACOSX/" !in path && Kind.of(n.substringAfterLast('.', "").lowercase()) == Kind.IMAGE
    }

    fun open(c: Context, item: Item): Book = when {
        item.isDir -> FolderBook(item)
        item.kind == Kind.PDF -> PdfBook(local(c, item))
        item.ext in setOf("zip", "cbz", "epub") -> ZipBook(item)
        item.ext in PackedBook.EXT -> packed(c, item) ?: ExtractedBook(c, item)
        item.kind == Kind.ARCHIVE -> ExtractedBook(c, item)
        item.kind == Kind.IMAGE -> FolderBook(item.copy(uri = Paths.parent(item.uri)!!, isDir = true))
        else -> throw StorageException("지원하지 않는 형식입니다")
    }

    /** 확장자와 내용이 다른 파일도 있어 앞머리를 보고 고른다. 이 방식으로 못 여는 파일이면 null */
    private fun packed(c: Context, item: Item): Book? = when (val f = PackedBook.format(item)) {
        PackedBook.Format.ZIP -> ZipBook(item)
        PackedBook.Format.OTHER -> null
        else -> PackedBook.open(c, item, f)
    }

    /** 표지로 쓸 첫 페이지. */
    fun cover(c: Context, item: Item): Any? {
        if (item.kind == Kind.IMAGE) return Vfs.of(item.uri).open(item.uri).use { it.readBytes() }
        if (item.isDir) {
            val list = Vfs.of(item.uri).list(item.uri).sortedWith(compareBy(Natural) { it.name })
            val first = list.firstOrNull { it.kind == Kind.IMAGE && !it.name.startsWith(".") }
                ?: list.firstOrNull { it.kind == Kind.ARCHIVE || it.kind == Kind.PDF } ?: return null
            return cover(c, first)
        }
        if (item.ext in PackedBook.EXT) packed(c, item)?.use { b ->
            return if (b.pages.isEmpty()) null else if (b is PackedBook) b.cover(if (Paths.isNetwork(item.uri)) 30L shl 20 else Long.MAX_VALUE) else b.bytes(0)
        }
        // 표지 하나 때문에 큰 원격 파일을 통째로 받지 않는다
        if (Paths.isNetwork(item.uri) && item.ext !in setOf("zip", "cbz", "epub") && item.size > 30L shl 20) return null
        if (item.ext in setOf("rar", "cbr", "7z", "cb7", "tar", "cbt")) return Libarchive.first(local(c, item), ::isPage)
        return open(c, item).use { b -> if (b.pages.isEmpty()) null else b.render(0, 480) ?: b.bytes(0) }
    }

    fun cacheDir(c: Context) = File(c.cacheDir, "books").apply { mkdirs() }
    fun key(item: Item): String = MessageDigest.getInstance("SHA-256").digest("${item.uri}|${item.size}|${item.time}".toByteArray())
        .take(16).joinToString("") { "%02x".format(it) }

    /** 원격 파일의 로컬 사본. 로컬 파일이면 그대로 돌려준다. */
    @Synchronized
    fun local(c: Context, item: Item): File {
        if (!Paths.isNetwork(item.uri)) return File(item.uri)
        val f = File(cacheDir(c), key(item) + "." + item.ext)
        if (f.exists() && (item.size == 0L || f.length() == item.size)) { f.setLastModified(System.currentTimeMillis()); return f }
        val part = File(f.path + ".part")
        Vfs.of(item.uri).open(item.uri).use { i -> part.outputStream().use { i.copyTo(it, 256 * 1024) } }
        if (item.size > 0 && part.length() != item.size) { part.delete(); throw StorageException("다운로드가 중간에 끊겼습니다") }
        if (!part.renameTo(f)) throw StorageException("캐시에 저장하지 못했습니다")
        trim(c, keep = f)
        return f
    }

    fun trim(c: Context, keep: File? = null, limit: Long = 2L shl 30) {
        val all = cacheDir(c).listFiles()?.sortedByDescending { it.lastModified() } ?: return
        var sum = 0L
        for (f in all) {
            sum += f.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
            if (sum > limit && f != keep) f.deleteRecursively()
        }
    }

    /** 항목마다 붙은 앞머리는 그 항목을 읽을 때만 확인한다. 미리 다 보면 원격에서는 쪽 수만큼 오가느라 느리다. */
    internal fun zip(ch: SeekableByteChannel) = ZipFile.builder().setSeekableByteChannel(ch).setIgnoreLocalFileHeader(true)

    /** 위처럼 열면 따로 적힌 유니코드 이름이 자동으로 적용되지 않아 직접 고른다 */
    internal fun zipName(e: ZipArchiveEntry): String {
        val u = e.getExtraField(UnicodePathExtraField.UPATH_ID) as? UnicodePathExtraField ?: return e.name
        if (e.generalPurposeBit.usesUTF8ForNames() || u.nameCRC32 != CRC32().apply { update(e.rawName) }.value) return e.name
        return u.unicodeName?.toString(Charsets.UTF_8) ?: e.name
    }

    internal fun sortPages(names: List<String>) = names.filter(::isPage).sortedWith(Natural)

    private class FolderBook(dir: Item) : Book {
        private val items = Vfs.of(dir.uri).list(dir.uri).filter { it.kind == Kind.IMAGE && !it.name.startsWith(".") }.sortedWith(compareBy(Natural) { it.name })
        override val pages = items.map { it.name }
        override fun bytes(i: Int) = Vfs.of(items[i].uri).open(items[i].uri).use { it.readBytes() }
    }

    private class ZipBook(item: Item) : Book {
        private val ch = Vfs.of(item.uri).channel(item.uri)
        private val zip: ZipFile
        private val entries: Map<String, ZipArchiveEntry>
        override val pages: List<String>
        init {
            try {
                // UTF-8 표시가 없는 이름은 EUC-KR(CP949)로 읽는다
                zip = Books.zip(ch).setCharset(Charset.forName("x-windows-949").takeIf { Charset.isSupported("x-windows-949") } ?: Charset.forName("EUC-KR")).get()
                entries = zip.entries.asSequence().filter { !it.isDirectory }.associateBy(::zipName)
                pages = sortPages(entries.keys.toList())
            } catch (e: Throwable) { ch.close(); throw e }
        }
        @Synchronized override fun bytes(i: Int): ByteArray {
            val e = entries.getValue(pages[i])
            if (e.generalPurposeBit.usesEncryption()) throw StorageException("암호가 걸린 압축 파일입니다")
            return zip.getInputStream(e).use { it.readBytes() }
        }
        override fun close() { zip.close(); ch.close() }
    }

    /** TAR 과 PackedBook 이 못 여는 파일: 한 번 풀어 두고 쓴다. */
    private class ExtractedBook(c: Context, item: Item) : Book {
        private val dir = File(cacheDir(c), key(item) + ".d")
        private val names: List<Pair<String, File>>
        init {
            synchronized(Books) {
                val index = File(dir, "index")
                if (!index.exists()) {
                    dir.deleteRecursively(); dir.mkdirs()
                    val list = ArrayList<String>()
                    Libarchive.each(local(c, item), ::isPage) { name, data -> File(dir, "${list.size}").writeBytes(data); list += name.replace('\n', ' '); true }
                    index.writeText(list.joinToString("\n"))
                    trim(c, keep = dir)
                } else dir.setLastModified(System.currentTimeMillis())
                names = index.readText().split('\n').filter { it.isNotEmpty() }.mapIndexed { i, n -> n to File(dir, "$i") }.sortedWith(compareBy(Natural) { it.first })
            }
        }
        override val pages = names.map { it.first }
        override fun bytes(i: Int) = names[i].second.readBytes()
    }

    private class PdfBook(file: File) : Book {
        private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        private val pdf = try { PdfRenderer(fd) } catch (e: SecurityException) { fd.close(); throw StorageException("암호가 걸린 PDF입니다") } catch (e: Throwable) { fd.close(); throw e }
        private var closed = false
        override val pages = List(pdf.pageCount) { "${it + 1}" }
        override fun bytes(i: Int): ByteArray = throw UnsupportedOperationException()
        @Synchronized override fun render(i: Int, width: Int): Bitmap? {
            if (closed) return null
            return pdf.openPage(i).use { p ->
                val s = minOf(width.toFloat() / p.width, 4096f / p.height)
                Bitmap.createBitmap((p.width * s).toInt().coerceAtLeast(1), (p.height * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
        @Synchronized override fun size(i: Int) = if (closed) null else pdf.openPage(i).use { it.width to it.height }
        @Synchronized override fun close() { if (!closed) { closed = true; pdf.close() } }
    }
}

private object Libarchive {
    fun first(f: File, want: (String) -> Boolean): ByteArray? {
        var r: ByteArray? = null
        each(f, want) { _, d -> r = d; false }
        return r
    }

    fun each(f: File, want: (String) -> Boolean, use: (String, ByteArray) -> Boolean) {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            val a = Archive.readNew()
            try {
                Archive.setCharset(a, "UTF-8".toByteArray())
                Archive.readSupportFilterAll(a)
                Archive.readSupportFormatAll(a)
                Archive.readOpenFd(a, fd.fd, 64 * 1024)
                while (true) {
                    val e = Archive.readNextHeader(a)
                    if (e == 0L) break
                    val name = ArchiveEntry.pathnameUtf8(e) ?: ArchiveEntry.pathname(e)?.let { String(it, Charset.forName("EUC-KR")) } ?: continue
                    if (ArchiveEntry.filetype(e) and OsConstants.S_IFMT != OsConstants.S_IFREG || !want(name)) continue
                    if (ArchiveEntry.isEncrypted(e)) throw StorageException("암호가 걸린 압축 파일입니다")
                    if (!use(name, read(a, if (ArchiveEntry.sizeIsSet(e)) ArchiveEntry.size(e) else 0))) break
                }
            } finally { Archive.free(a) }
        }
    }

    private fun read(a: Long, hint: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream(hint.coerceIn(0, 64L shl 20).toInt())
        val buf = ByteBuffer.allocateDirect(256 * 1024)
        val tmp = ByteArray(buf.capacity())
        while (true) {
            buf.clear()
            Archive.readData(a, buf)
            buf.flip()
            val n = buf.remaining()
            if (n == 0) return out.toByteArray()
            buf.get(tmp, 0, n)
            out.write(tmp, 0, n)
        }
    }
}
