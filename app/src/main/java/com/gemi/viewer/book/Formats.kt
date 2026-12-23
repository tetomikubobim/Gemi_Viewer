package com.gemi.viewer.book

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import com.awxkee.jxlcoder.JxlCoder
import com.caverock.androidsvg.SVG
import com.github.penfeizhou.animation.apng.APNGDrawable
import com.github.penfeizhou.animation.loader.ByteBufferLoader
import org.beyka.tiffbitmapfactory.TiffBitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** 안드로이드가 직접 읽지 못하는 형식을 처리한다. 확장자가 아니라 내용으로 판별한다. */
object Formats {
    private fun ByteArray.at(o: Int, vararg v: Int) = size >= o + v.size && v.indices.all { this[o + it] == v[it].toByte() }

    private fun isTiff(b: ByteArray) = b.at(0, 0x49, 0x49, 0x2A, 0) || b.at(0, 0x4D, 0x4D, 0, 0x2A)
    private fun isJxl(b: ByteArray) = b.at(0, 0xFF, 0x0A) || b.at(0, 0, 0, 0, 0x0C, 0x4A, 0x58, 0x4C, 0x20)
    private fun isSvg(b: ByteArray): Boolean {
        val head = String(b, 0, minOf(b.size, 1024), Charsets.UTF_8).trimStart('\uFEFF', ' ', '\r', '\n', '\t')
        return head.startsWith("<") && "<svg" in String(b, 0, minOf(b.size, 8192), Charsets.UTF_8)
    }

    /** acTL 조각이 IDAT 앞에 있으면 움직이는 PNG */
    fun isApng(b: ByteArray): Boolean {
        if (!b.at(0, 0x89, 0x50, 0x4E, 0x47)) return false
        var p = 8
        while (p + 8 <= b.size) {
            val len = ByteBuffer.wrap(b, p, 4).int
            if (b.at(p + 4, 0x61, 0x63, 0x54, 0x4C)) return true
            if (len < 0 || b.at(p + 4, 0x49, 0x44, 0x41, 0x54)) return false
            p += 12 + len
        }
        return false
    }

    fun apng(b: ByteArray): Drawable = APNGDrawable(object : ByteBufferLoader() {
        override fun getByteBuffer(): ByteBuffer = ByteBuffer.wrap(b)
    })

    /** 특수 형식이면 JPEG/PNG 로 바꿔 이후 처리(확대, 여백 제거, 긴 이미지)를 똑같이 쓴다. */
    fun normalize(c: Context, b: ByteArray): ByteArray {
        val bmp = when {
            isTiff(b) -> tiff(c, b)
            isJxl(b) -> JxlCoder.decode(b)
            isSvg(b) -> svg(b)
            else -> return b
        }
        val soft = if (bmp.config == Bitmap.Config.HARDWARE || bmp.config == Bitmap.Config.RGBA_F16) bmp.copy(Bitmap.Config.ARGB_8888, false) else bmp
        val out = ByteArrayOutputStream()
        soft.compress(if (soft.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, out)
        return out.toByteArray()
    }

    private fun tiff(c: Context, b: ByteArray): Bitmap {
        val f = File.createTempFile("page", ".tif", c.cacheDir)
        try {
            f.writeBytes(b)
            val o = TiffBitmapFactory.Options().apply { inThrowException = true; inUseOrientationTag = true; inAvailableMemory = 512L shl 20 }
            return TiffBitmapFactory.decodeFile(f, o)?.apply { if (o.outSamplePerPixel in 1..3) setHasAlpha(false) } ?: throw IOException("TIFF를 읽지 못했습니다")
        } finally { f.delete() }
    }

    private fun svg(b: ByteArray): Bitmap {
        val s = SVG.getFromInputStream(b.inputStream())
        val box = s.documentViewBox
        val w = s.documentWidth.takeIf { it > 0 } ?: box?.width() ?: 1000f
        val h = s.documentHeight.takeIf { it > 0 } ?: box?.height() ?: 1000f
        if (box == null) s.setDocumentViewBox(0f, 0f, w, h)
        val k = 2048f / maxOf(w, h)
        s.setDocumentWidth("100%"); s.setDocumentHeight("100%")
        return Bitmap.createBitmap((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { s.renderToCanvas(Canvas(it)) }
    }
}
