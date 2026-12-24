package com.gemi.viewer.storage

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.SeekableByteChannel

/** uri: 로컬은 절대 경로, 네트워크는 smb://서버id/공유/경로 또는 dav://서버id/경로 (인코딩하지 않은 원문). */
data class Item(val uri: String, val name: String, val isDir: Boolean, val size: Long = 0, val time: Long = 0) {
    val ext: String get() = if (isDir) "" else name.substringAfterLast('.', "").lowercase()
    val kind: Kind get() = if (isDir) Kind.DIR else Kind.of(ext)
}

enum class Kind {
    DIR, IMAGE, ARCHIVE, PDF, TEXT, OTHER;

    val readable get() = this == IMAGE || this == ARCHIVE || this == PDF || this == TEXT

    companion object {
        private val image = setOf("jpg", "jpeg", "jpe", "jfif", "png", "apng", "gif", "webp", "bmp", "dib", "avif", "heic", "heif", "tif", "tiff", "svg", "ico", "jxl", "wbmp", "dng")
        private val archive = setOf("zip", "cbz", "rar", "cbr", "7z", "cb7", "tar", "cbt", "epub")
        private val animated = setOf("gif", "webp", "avif", "apng")
        fun of(ext: String) = when (ext) {
            in image -> IMAGE
            in archive -> ARCHIVE
            "pdf" -> PDF
            "txt" -> TEXT
            else -> OTHER
        }
        fun mayAnimate(name: String) = name.substringAfterLast('.', "").lowercase() in animated
    }
}

interface Backend {
    fun list(uri: String): List<Item>
    fun stat(uri: String): Item?
    fun open(uri: String): InputStream
    /** block: 원격에서 한 번에 받을 크기 */
    fun channel(uri: String, block: Int = 256 * 1024): SeekableByteChannel
    fun create(uri: String): OutputStream
    fun mkdir(uri: String)
    fun delete(item: Item)
    /** 같은 서버 안에서만 호출된다. 대상이 이미 있으면 실패해야 한다. */
    fun rename(from: Item, toUri: String)
}

object Paths {
    fun isNetwork(uri: String) = uri.startsWith("smb://") || uri.startsWith("dav://")
    fun root(uri: String) = if (isNetwork(uri)) uri.split('/').take(3).joinToString("/") else "/"
    fun name(uri: String) = uri.trimEnd('/').substringAfterLast('/')
    fun child(dir: String, name: String) = dir.trimEnd('/') + "/" + name
    fun parent(uri: String): String? {
        val u = uri.trimEnd('/')
        if (u.isEmpty() || u == root(uri)) return null
        return u.substringBeforeLast('/').ifEmpty { "/" }
    }
    fun isInside(uri: String, dir: String) = uri == dir || uri.startsWith(dir.trimEnd('/') + "/")
    fun validName(n: String) = n.isNotBlank() && n != "." && n != ".." && n.none { it in "/\\:*?\"<>|" || it < ' ' }

    /** "a.zip" 이 있으면 "a (2).zip" */
    fun unique(name: String, taken: Set<String>): String {
        val lower = taken.mapTo(HashSet()) { it.lowercase() }
        if (name.lowercase() !in lower) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var i = 2
        while (true) {
            val n = "${name.substring(0, dot)} ($i)${name.substring(dot)}"
            if (n.lowercase() !in lower) return n
            i++
        }
    }
}

class StorageException(message: String, cause: Throwable? = null) : IOException(message, cause)
