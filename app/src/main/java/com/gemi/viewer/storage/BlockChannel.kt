package com.gemi.viewer.storage

import java.nio.ByteBuffer
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel

/** 원격 파일을 블록 단위로 읽고 최근 블록을 기억하는 채널. 압축 파일을 통째로 받지 않고 열 수 있게 한다. */
class BlockChannel(
    private val length: Long,
    private val readAt: (Long, ByteArray) -> Int,
    private val onClose: () -> Unit,
    private val blockSize: Int = 256 * 1024,
    private val maxBlocks: Int = 24,
) : SeekableByteChannel {
    private var pos = 0L
    private var open = true
    private val blocks = object : LinkedHashMap<Long, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Long, ByteArray>) = size > maxBlocks
    }

    @Synchronized
    override fun read(dst: ByteBuffer): Int {
        if (pos >= length) return -1
        if (!dst.hasRemaining()) return 0
        var total = 0
        while (dst.hasRemaining() && pos < length) {
            val idx = pos / blockSize
            val block = blocks[idx] ?: run {
                val start = idx * blockSize
                val b = ByteArray(minOf(blockSize.toLong(), length - start).toInt())
                val n = readAt(start, b)
                if (n != b.size) throw StorageException("파일을 끝까지 읽지 못했습니다 ($n/${b.size})")
                blocks[idx] = b
                b
            }
            val off = (pos % blockSize).toInt()
            val n = minOf(dst.remaining(), block.size - off)
            dst.put(block, off, n)
            pos += n
            total += n
        }
        return total
    }

    @Synchronized override fun position() = pos
    @Synchronized override fun position(p: Long): SeekableByteChannel { require(p >= 0); pos = p; return this }
    override fun size() = length
    override fun isOpen() = open
    @Synchronized override fun close() { if (open) { open = false; blocks.clear(); onClose() } }
    override fun write(src: ByteBuffer): Int = throw NonWritableChannelException()
    override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()
}
