package com.gemi.viewer.storage

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption

object LocalBackend : Backend {
    private fun File.item() = Item(path, name, isDirectory, if (isDirectory) 0 else length(), lastModified())

    override fun list(uri: String): List<Item> =
        (File(uri).listFiles() ?: throw StorageException("폴더를 읽을 수 없습니다: $uri")).map { it.item() }

    override fun stat(uri: String) = File(uri).takeIf { it.exists() }?.item()
    override fun open(uri: String): InputStream = File(uri).inputStream()
    override fun channel(uri: String, block: Int): SeekableByteChannel = Files.newByteChannel(File(uri).toPath(), StandardOpenOption.READ)
    override fun create(uri: String): OutputStream = Files.newOutputStream(File(uri).toPath(), StandardOpenOption.CREATE_NEW)
    override fun mkdir(uri: String) {
        if (!File(uri).mkdir()) throw StorageException("폴더를 만들 수 없습니다")
    }

    override fun delete(item: Item) {
        val f = File(item.uri)
        // 심볼릭 링크를 따라가서 바깥 파일을 지우지 않도록 한다
        if (f.isDirectory && !Files.isSymbolicLink(f.toPath())) f.listFiles()?.forEach { delete(it.item()) }
        if (!f.delete()) throw StorageException("삭제하지 못했습니다: ${f.name}")
    }

    override fun rename(from: Item, toUri: String) {
        val to = File(toUri)
        val caseOnly = from.uri.equals(toUri, ignoreCase = true)
        if (to.exists() && !caseOnly) throw StorageException("이미 있는 이름입니다: ${to.name}")
        if (!File(from.uri).renameTo(to)) throw StorageException("이동하지 못했습니다: ${from.name}")
    }
}
