package com.gemi.viewer.book

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.decode.DataSource
import coil.decode.ImageDecoderDecoder
import coil.decode.ImageSource
import coil.disk.DiskCache
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.memory.MemoryCache
import coil.transform.Transformation
import kotlin.math.abs
import com.gemi.viewer.storage.Item
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.io.File

data class Cover(val item: Item)

/** 목록에서 바로 재생하는 움짤 */
data class Moving(val item: Item)

/** 뷰어 한 페이지. session 은 책을 열 때마다 달라진다. */
class Page(val book: OpenBook, val index: Int) {
    val key get() = "${book.session}#$index"
    override fun equals(other: Any?) = other is Page && other.key == key
    override fun hashCode() = key.hashCode()
}

data class PageInfo(val w: Int, val h: Int, val animated: Boolean, val tall: Boolean)

/** 스캔본의 단색 여백을 잘라낸다. */
object CropBorders : Transformation {
    override val cacheKey = "crop"
    override suspend fun transform(input: Bitmap, size: coil.size.Size): Bitmap {
        val src = if (input.config == Bitmap.Config.HARDWARE) input.copy(Bitmap.Config.ARGB_8888, false) else input
        val w = src.width; val h = src.height
        val base = src.getPixel(0, 0)
        fun differs(c: Int) = maxOf(abs(Color.red(c) - Color.red(base)), abs(Color.green(c) - Color.green(base)), abs(Color.blue(c) - Color.blue(base))) > 40
        val row = IntArray(w); val col = IntArray(h)
        fun rowBlank(y: Int): Boolean { src.getPixels(row, 0, w, 0, y, w, 1); return row.count(::differs) <= w / 200 }
        fun colBlank(x: Int): Boolean { src.getPixels(col, 0, 1, x, 0, 1, h); return col.count(::differs) <= h / 200 }
        val mx = w / 4; val my = h / 4
        var t = 0; while (t < my && rowBlank(t)) t++
        var b = h - 1; while (b > h - my && rowBlank(b)) b--
        var l = 0; while (l < mx && colBlank(l)) l++
        var r = w - 1; while (r > w - mx && colBlank(r)) r--
        return if (l + t + (w - 1 - r) + (h - 1 - b) < 8) input else Bitmap.createBitmap(src, l, t, r - l + 1, b - t + 1)
    }
}

/** 흐린 스캔본의 윤곽을 또렷하게 한다. n 은 1~3 */
class Sharpen(private val n: Int) : Transformation {
    override val cacheKey = "sharp$n"
    override suspend fun transform(input: Bitmap, size: coil.size.Size): Bitmap {
        val src = if (input.config == Bitmap.Config.ARGB_8888) input else input.copy(Bitmap.Config.ARGB_8888, false)
        val w = src.width; val h = src.height
        if (w < 3 || h < 3) return input
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        var up = IntArray(w); var mid = IntArray(w); var down = IntArray(w); val row = IntArray(w)
        src.getPixels(mid, 0, w, 0, 0, w, 1); mid.copyInto(up)
        for (y in 0 until h) {
            if (y + 1 < h) src.getPixels(down, 0, w, 0, y + 1, w, 1) else mid.copyInto(down)
            sharpenRow(up, mid, down, row, n * 48)
            out.setPixels(row, 0, w, 0, y, w, 1)
            val t = up; up = mid; mid = down; down = t
        }
        return out
    }
}

/** 이웃과의 차이를 a/256 만큼 더한다 */
internal fun sharpenRow(up: IntArray, mid: IntArray, down: IntArray, out: IntArray, a: Int) {
    val w = mid.size
    for (x in 0 until w) {
        val c = mid[x]; val l = mid[if (x > 0) x - 1 else 0]; val r = mid[if (x < w - 1) x + 1 else w - 1]; val u = up[x]; val d = down[x]
        var p = c and (0xFF shl 24)
        var s = 16
        while (s >= 0) {
            val v = c shr s and 255
            p = p or ((v + (a * (4 * v - (l shr s and 255) - (r shr s and 255) - (u shr s and 255) - (d shr s and 255)) shr 8)).coerceIn(0, 255) shl s)
            s -= 8
        }
        out[x] = p
    }
}

class OpenBook(private val ctx: Context, val item: Item, val book: Book) {
    val session = "${Books.key(item)}-${counter.incrementAndGet()}"
    // 앞뒤 페이지 원본을 들고 있어 움짤도 넘기자마자 재생된다
    private val cache = object : LruCache<Int, ByteArray>((Runtime.getRuntime().maxMemory() / 6).toInt().coerceAtMost(128 shl 20)) {
        override fun sizeOf(k: Int, v: ByteArray) = v.size
    }
    // 아직 안 풀린 쪽을 기다리는 동안 다른 쪽이 막히지 않게 쪽마다 따로 잠근다
    private val locks = java.util.concurrent.ConcurrentHashMap<Int, Any>()
    fun bytes(i: Int): ByteArray = cache.get(i) ?: synchronized(locks.computeIfAbsent(i) { Any() }) {
        cache.get(i) ?: Formats.normalize(ctx, book.bytes(i)).also { cache.put(i, it) }
    }
    private val infos = java.util.concurrent.ConcurrentHashMap<Int, PageInfo>()
    fun cached(i: Int): PageInfo? = infos[i]
    fun info(i: Int): PageInfo = infos.getOrPut(i) {
        book.size(i)?.let { return@getOrPut PageInfo(it.first, it.second, false, false) }
        val b = bytes(i)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth <= 0) runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(b))) { _, h, _ -> o.outWidth = h.size.width; o.outHeight = h.size.height }
        }
        if (o.outWidth <= 0) throw java.io.IOException("이미지가 손상되었거나 지원하지 않는 형식입니다")
        val turned = o.outMimeType == "image/jpeg" && runCatching { android.media.ExifInterface(b.inputStream()).getAttributeInt("Orientation", 1) }.getOrDefault(1) >= 5
        val w = if (turned) o.outHeight else o.outWidth
        val h = if (turned) o.outWidth else o.outHeight
        val moving = isAnimated(b)
        PageInfo(w, h, moving, !moving && !turned && h > 4096 && h > w * 3 && o.outMimeType in setOf("image/jpeg", "image/png", "image/webp"))
    }
    fun close() { cache.evictAll(); runCatching { book.close() } }
    private companion object { val counter = java.util.concurrent.atomic.AtomicInteger() }
}

fun isAnimated(b: ByteArray): Boolean {
    fun at(o: Int, s: String) = b.size >= o + s.length && s.indices.all { b[o + it] == s[it].code.toByte() }
    return Formats.isApng(b) || at(0, "GIF8") || (at(0, "RIFF") && at(8, "WEBP") && at(12, "VP8X") && b.size > 20 && b[20].toInt() and 2 != 0) || at(4, "ftypavis")
}

@OptIn(ExperimentalCoilApi::class)
object Images {
    lateinit var loader: ImageLoader
        private set
    private val coverSlots = Semaphore(4)

    fun init(c: Context) {
        loader = ImageLoader.Builder(c)
            .components {
                add(Keyer<Cover> { d, _ -> "cover:" + Books.key(d.item) })
                add(Keyer<Page> { d, _ -> d.key })
                add(Fetcher.Factory<Cover> { d, o, l -> Fetcher { cover(c, d, l, o.diskCacheKey ?: ("cover:" + Books.key(d.item))) } })
                add(Fetcher.Factory<Page> { d, o, _ -> Fetcher { page(c, d, o.size.width.let { (it as? coil.size.Dimension.Pixels)?.px ?: 1440 }) } })
                add(Fetcher.Factory<Moving> { d, _, _ -> Fetcher {
                    val b = coverSlots.withPermit { com.gemi.viewer.storage.Vfs.of(d.item.uri).open(d.item.uri).use { it.readBytes() } }
                    source(c, Formats.normalize(c, b))
                } })
                add(ImageDecoderDecoder.Factory())
            }
            .memoryCache { MemoryCache.Builder(c).maxSizePercent(0.3).build() }
            .diskCache { DiskCache.Builder().directory(File(c.cacheDir, "covers")).maxSizeBytes(300L shl 20).build() }
            .crossfade(false)
            .build()
    }

    private fun source(c: Context, b: ByteArray): FetchResult =
        if (Formats.isApng(b)) DrawableResult(Formats.apng(b), false, DataSource.DISK)
        else SourceResult(ImageSource(Buffer().write(b), c), null, DataSource.DISK)

    private fun page(c: Context, p: Page, width: Int): FetchResult {
        p.book.book.render(p.index, width)?.let { return DrawableResult(BitmapDrawable(c.resources, it), true, DataSource.DISK) }
        return source(c, p.book.bytes(p.index))
    }

    /** 줄인 표지만 디스크에 남겨 다음부터는 원본을 열지 않는다. */
    private suspend fun cover(c: Context, d: Cover, l: ImageLoader, key: String): FetchResult? {
        val disk = l.diskCache
        disk?.openSnapshot(key)?.let { return SourceResult(ImageSource(it.data, disk.fileSystem, key, it), "image/jpeg", DataSource.DISK) }
        return coverSlots.withPermit {
            val bmp = when (val r = Books.cover(c, d.item)) {
                is Bitmap -> r
                is ByteArray -> shrink(Formats.normalize(c, r))
                else -> null
            } ?: throw java.io.IOException("표지 없음")
            val out = ByteArrayOutputStream()
            @Suppress("DEPRECATION")
            bmp.compress(if (bmp.hasAlpha()) Bitmap.CompressFormat.WEBP else Bitmap.CompressFormat.JPEG, 85, out)
            val bytes = out.toByteArray()
            disk?.openEditor(key)?.let { e -> runCatching { disk.fileSystem.write(e.data) { write(bytes) }; e.commit() }.onFailure { _ -> e.abort() } }
            SourceResult(ImageSource(Buffer().write(bytes), c), null, DataSource.DISK)
        }
    }

    private fun shrink(b: ByteArray): Bitmap = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(b))) { d, info, _ ->
        d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        val s = maxOf(480f / info.size.width, 480f / info.size.height).coerceAtMost(1f)
        d.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
    }
}
