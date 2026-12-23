package com.gemi.viewer.storage

import com.gemi.viewer.data.Db
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** uri 만 보고 알맞은 저장소로 보내는 창구 */
object Vfs {
    private val backends = ConcurrentHashMap<String, Backend>()

    fun of(uri: String): Backend {
        if (!Paths.isNetwork(uri)) return LocalBackend
        val root = Paths.root(uri)
        return backends.getOrPut(root) {
            val s = Db.server(root.substringAfterLast('/').toLong()) ?: throw StorageException("삭제된 서버입니다")
            if (s.type == "smb") SmbBackend(s) else DavBackend(s)
        }
    }

    fun forget(server: Server) { backends.remove(server.uri) }
    fun reset() = backends.clear()

    /** 화면에 보여줄 경로 */
    fun display(uri: String): String {
        if (!Paths.isNetwork(uri)) return uri.replace("/storage/emulated/0", "내장 저장소")
        val root = Paths.root(uri)
        return (Db.server(root.substringAfterLast('/').toLong())?.name ?: "?") + uri.removePrefix(root)
    }
}

/** 복사/이동. 도중에 실패해도 원본은 남는다. */
class FileJob(private val cancelled: () -> Boolean, private val progress: (name: String, bytes: Long) -> Unit) {
    private var bytes = 0L

    fun run(items: List<Item>, destDir: String, move: Boolean, onMoved: (String, String) -> Unit = { _, _ -> }) {
        val taken = Vfs.of(destDir).list(destDir).mapTo(HashSet()) { it.name }
        for (item in items) {
            check()
            if (item.isDir && Paths.isInside(destDir, item.uri)) throw StorageException("폴더를 자기 자신 안으로 옮길 수 없습니다: ${item.name}")
            if (move && Paths.parent(item.uri) == destDir.trimEnd('/')) continue
            val name = Paths.unique(item.name, taken)
            taken += name
            val to = Paths.child(destDir, name)
            progress(item.name, bytes)
            if (move && sameVolume(item.uri, destDir)) Vfs.of(item.uri).rename(item, to)
            else {
                copy(item, to)
                if (move) Vfs.of(item.uri).delete(item)
            }
            if (move) onMoved(item.uri, to)
        }
    }

    private fun check() { if (cancelled()) throw StorageException("취소했습니다") }

    private fun volume(uri: String) = when {
        uri.startsWith("smb://") -> uri.split('/').take(4).joinToString("/")
        Paths.isNetwork(uri) -> Paths.root(uri)
        uri.startsWith("/storage/emulated/") || uri.startsWith("/sdcard") -> "internal"
        else -> uri.split('/').take(3).joinToString("/")
    }
    private fun sameVolume(a: String, b: String) = volume(a) == volume(b)

    private fun copy(item: Item, to: String) {
        check()
        if (item.isDir) {
            Vfs.of(to).mkdir(to)
            Vfs.of(item.uri).list(item.uri).forEach { copy(it, Paths.child(to, it.name)) }
            return
        }
        progress(item.name, bytes)
        var created = false
        var copied = 0L
        try {
            Vfs.of(item.uri).open(item.uri).use { input ->
                Vfs.of(to).create(to).use { out ->
                    created = true
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        check()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        copied += n; bytes += n
                        progress(item.name, bytes)
                    }
                }
            }
            if (item.size > 0 && copied != item.size) throw StorageException("복사한 크기가 다릅니다: ${item.name}")
        } catch (e: Throwable) {
            // 이 작업이 직접 만든 미완성 파일만 치운다
            if (created) runCatching { Vfs.of(to).delete(Item(to, Paths.name(to), false)) }
            throw e
        }
        if (!Paths.isNetwork(to) && item.time > 0) File(to).setLastModified(item.time)
    }
}
