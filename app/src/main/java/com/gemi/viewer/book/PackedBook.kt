package com.gemi.viewer.book

import android.content.Context
import com.gemi.viewer.data.Natural
import com.gemi.viewer.storage.Item
import com.gemi.viewer.storage.Paths
import com.gemi.viewer.storage.StorageException
import com.gemi.viewer.storage.Vfs
import net.sf.sevenzipjbinding.*
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel

/**
 * RAR/7Z 를 통째로 받지 않고 읽는다.
 * 쪽마다 따로 압축돼 있으면 그 쪽만 꺼내고, 묶어서 압축돼 있으면(솔리드) 뒤에서 앞부터 풀면서 풀린 쪽부터 내준다.
 */
internal class PackedBook private constructor(private val c: Context, private val item: Item, private val src: Source, private val zip: IInArchive) : Book {
    enum class Format { RAR4, RAR5, SEVEN, ZIP, OTHER }
    private class Entry(val index: Int, val name: String, val size: Long, val locked: Boolean)

    private val entries: List<Entry> = (0 until zip.numberOfItems).mapNotNull { i ->
        val name = zip.getStringProperty(i, PropID.PATH)?.replace('\\', '/') ?: return@mapNotNull null
        if (zip.getProperty(i, PropID.IS_FOLDER) == true || !Books.isPage(name)) null
        else Entry(i, name, (zip.getProperty(i, PropID.SIZE) as? Number)?.toLong() ?: 0, zip.getProperty(i, PropID.ENCRYPTED) == true)
    }.sortedWith(compareBy(Natural) { it.name })
    override val pages = entries.map { it.name }
    private val solid = zip.getArchiveProperty(PropID.SOLID) == true

    private val dir = File(Books.cacheDir(c), Books.key(item) + ".p")
    /** zip 은 한 번에 한 스레드만 쓴다 */
    private val use = Any()
    /** 아래 세 값과 dir 의 새 파일을 지킨다 */
    private val state = Object()
    private var worker: Thread? = null
    private var error: Throwable? = null
    @Volatile private var closed = false

    override fun bytes(i: Int): ByteArray {
        val e = entries[i]
        if (e.locked) throw StorageException(LOCKED)
        if (!solid) return one(e)
        val f = File(dir, "${e.index}")
        synchronized(state) {
            while (!f.exists()) {
                if (closed) throw StorageException("닫은 책입니다")
                error?.let { error = null; throw StorageException(it.message ?: "압축을 풀지 못했습니다", it) }
                if (worker == null) worker = Thread(::unpackAll, "unpack").apply { start() }
                state.wait()
            }
        }
        return f.readBytes()
    }

    /** 첫 쪽. 앞에서부터 limit 넘게 풀어야 나오면 포기한다. */
    fun cover(limit: Long): ByteArray? {
        val e = entries[0]
        if (e.locked) return null
        File(dir, "${e.index}").let { if (solid && it.exists()) return it.readBytes() }
        if (solid && (0..e.index).sumOf { (zip.getProperty(it, PropID.SIZE) as? Number)?.toLong() ?: 0 } > limit) return null
        return one(e)
    }

    private fun one(e: Entry): ByteArray = synchronized(use) {
        if (closed) throw StorageException("닫은 책입니다")
        var r: ByteArray? = null
        extract(listOf(e)) { _, d -> r = d }
        r ?: throw StorageException("압축을 풀지 못했습니다")
    }

    private fun unpackAll() {
        try {
            synchronized(use) {
                if (closed) return
                dir.mkdirs(); dir.setLastModified(System.currentTimeMillis())
                val todo = entries.filter { !it.locked && !File(dir, "${it.index}").exists() }.sortedBy { it.index }
                extract(todo) { e, d ->
                    val part = File(dir, "${e.index}.part")
                    part.writeBytes(d)
                    synchronized(state) { if (!part.renameTo(File(dir, "${e.index}"))) throw IOException("캐시에 저장하지 못했습니다"); state.notifyAll() }
                }
                Books.trim(c, keep = dir)
            }
            if (!closed && entries.any { !it.locked && !File(dir, "${it.index}").exists() }) throw StorageException("압축을 풀지 못했습니다")
        } catch (t: Throwable) {
            synchronized(state) { error = t }
        } finally { synchronized(state) { worker = null; state.notifyAll() } }
    }

    private fun extract(list: List<Entry>, done: (Entry, ByteArray) -> Unit) {
        val by = list.associateBy { it.index }
        var bad: Throwable? = null
        val cb = object : IArchiveExtractCallback, ICryptoGetTextPassword {
            private var now: Entry? = null
            private var out = ByteArrayOutputStream()
            override fun getStream(i: Int, mode: ExtractAskMode): ISequentialOutStream? {
                now = null
                if (mode != ExtractAskMode.EXTRACT) return null
                val e = by[i] ?: return null
                now = e
                out = ByteArrayOutputStream(e.size.coerceIn(0, 64L shl 20).toInt())
                return ISequentialOutStream { d -> if (closed) throw SevenZipException("closed"); out.write(d); d.size }
            }
            override fun prepareOperation(mode: ExtractAskMode) {}
            override fun setOperationResult(r: ExtractOperationResult) {
                val e = now ?: return
                now = null
                try {
                    if (r != ExtractOperationResult.OK) throw StorageException(if (r == ExtractOperationResult.UNSUPPORTEDMETHOD) "지원하지 않는 압축 방식입니다" else "압축 파일이 손상되었습니다")
                    done(e, out.toByteArray())
                } catch (t: Throwable) { bad = t; throw SevenZipException(t) }
            }
            override fun setTotal(n: Long) {}
            override fun setCompleted(n: Long) { if (closed) throw SevenZipException("closed") }
            override fun cryptoGetTextPassword(): String { bad = StorageException(LOCKED); throw SevenZipException(LOCKED) }
        }
        src.bad = null
        try { zip.extract(IntArray(list.size) { list[it].index }.also { it.sort() }, false, cb) }
        catch (e: SevenZipException) { throw src.bad ?: bad ?: StorageException("압축을 풀지 못했습니다", e) }
        (src.bad ?: bad)?.let { throw it }
    }

    override fun close() {
        if (closed) return
        closed = true
        synchronized(state) { state.notifyAll() }
        // 풀던 작업이 멈출 때까지 화면을 붙잡지 않는다
        Thread { synchronized(use) { runCatching { zip.close() }; src.close() } }.start()
    }

    /** 목록을 읽을 때는 조금씩, 내용을 읽을 때는 크게 받는다. 목록 부분은 남겨 두어 다음에는 바로 연다. */
    private class Source(item: Item, private val heads: File) : IInStream {
        private val backend = Vfs.of(item.uri)
        private val uri = item.uri
        private val small: SeekableByteChannel = backend.channel(uri, HEAD)
        private var large: SeekableByteChannel? = null
        private val kept = HashMap<Long, ByteArray>()
        private var fresh = false
        private var listing = true
        private val size = small.size()
        private var pos = 0L
        @Volatile var bad: Throwable? = null

        init {
            if (heads.exists()) runCatching {
                DataInputStream(heads.inputStream().buffered()).use { i -> repeat(i.readInt()) { val k = i.readLong(); kept[k] = ByteArray(i.readInt()).also(i::readFully) } }
            }.onFailure { kept.clear() }
        }

        @Synchronized override fun seek(offset: Long, origin: Int): Long {
            pos = when (origin) { IInStream.SEEK_SET -> offset; IInStream.SEEK_CUR -> pos + offset; else -> size + offset }
            if (pos < 0) throw SevenZipException("seek")
            return pos
        }

        @Synchronized override fun read(d: ByteArray): Int = try {
            if (pos >= size || d.isEmpty()) 0
            else {
                val n = if (listing) {
                    val k = pos / HEAD
                    val b = kept.getOrPut(k) { fresh = true; ByteArray(minOf(HEAD.toLong(), size - k * HEAD).toInt()).also { fill(small, k * HEAD, it) } }
                    val off = (pos % HEAD).toInt()
                    minOf(d.size, b.size - off).also { b.copyInto(d, 0, off, off + it) }
                } else {
                    val ch = large ?: backend.channel(uri, 1 shl 20).also { large = it }
                    ch.position(pos); ch.read(ByteBuffer.wrap(d)).coerceAtLeast(0)
                }
                pos += n
                n
            }
        } catch (t: Throwable) { bad = t; throw SevenZipException(t) }

        private fun fill(ch: SeekableByteChannel, at: Long, b: ByteArray) {
            ch.position(at)
            val w = ByteBuffer.wrap(b)
            while (w.hasRemaining()) if (ch.read(w) < 0) throw StorageException("파일을 끝까지 읽지 못했습니다")
        }

        /** 목록을 다 읽었다. 새로 남긴 것이 있으면 true */
        @Synchronized fun listed(keep: Boolean): Boolean {
            listing = false
            val save = keep && fresh
            if (save) runCatching {
                val part = File(heads.path + "." + System.nanoTime())
                DataOutputStream(part.outputStream().buffered()).use { o -> o.writeInt(kept.size); kept.forEach { (k, v) -> o.writeLong(k); o.writeInt(v.size); o.write(v) } }
                if (!part.renameTo(heads)) part.delete()
            }
            kept.clear()
            return save
        }

        @Synchronized override fun close() { runCatching { small.close() }; runCatching { large?.close() } }
        private companion object { const val HEAD = 4096 }
    }

    companion object {
        val EXT = setOf("rar", "cbr", "7z", "cb7")
        private const val LOCKED = "암호가 걸린 압축 파일입니다"

        fun format(item: Item): Format = Vfs.of(item.uri).channel(item.uri, 4096).use { ch ->
            val b = ByteBuffer.allocate(8)
            while (b.hasRemaining() && ch.read(b) > 0) { /* 다 찰 때까지 */ }
            val s = String(b.array(), Charsets.ISO_8859_1)
            when {
                s.startsWith("Rar!\u001a\u0007\u0000") -> Format.RAR4
                s.startsWith("Rar!\u001a\u0007\u0001\u0000") -> Format.RAR5
                s.startsWith("7z\u00bc\u00af\u0027\u001c") -> Format.SEVEN
                s.startsWith("PK\u0003\u0004") -> Format.ZIP
                else -> Format.OTHER
            }
        }

        fun open(c: Context, item: Item, f: Format): PackedBook? {
            val src = Source(item, File(Books.cacheDir(c), Books.key(item) + ".head"))
            var zip: IInArchive? = null
            var asked = false
            try {
                val cb = object : IArchiveOpenCallback, ICryptoGetTextPassword {
                    override fun setTotal(files: Long?, bytes: Long?) {}
                    override fun setCompleted(files: Long?, bytes: Long?) {}
                    override fun cryptoGetTextPassword(): String { asked = true; throw SevenZipException(LOCKED) }
                }
                zip = SevenZip.openInArchive(when (f) { Format.RAR4 -> ArchiveFormat.RAR; Format.RAR5 -> ArchiveFormat.RAR5; else -> ArchiveFormat.SEVEN_ZIP }, src, cb)
                val b = PackedBook(c, item, src, zip)
                if (src.listed(keep = Paths.isNetwork(item.uri))) Books.trim(c)
                return b
            } catch (e: Throwable) {
                runCatching { zip?.close() }; src.close()
                if (asked) throw StorageException(LOCKED)
                src.bad?.let { throw it }
                if (e is SevenZipException) return null
                throw e
            }
        }
    }
}
