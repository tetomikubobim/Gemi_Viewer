package com.gemi.viewer.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gemi.viewer.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.text.Normalizer

/** 어느 기기에서 어디까지 읽었는지. 책은 이름 대신 key 로만 구분한다. */
data class Mark(val key: String, val page: Int, val pages: Int, val opened: Long)

/**
 * 읽던 위치를 네트워크 폴더로 주고받는다.
 * 기기마다 자기 파일에만 쓰므로 두 기기가 동시에 저장해도 서로 덮어쓰지 않는다.
 */
object Sync {
    const val DIR = ".gemi-sync"
    private const val HEAD = "gemi-sync 1"
    private const val MAX = 2000

    // ---- 주고받는 내용 ----

    /** 기기마다 경로가 다르므로 이름과 크기로 같은 책을 찾는다. 폴더는 크기가 없어 윗폴더 이름까지 본다. */
    fun key(i: Item): String {
        val up = Paths.parent(i.uri)?.takeIf { it != Paths.root(it) }?.let(Paths::name).orEmpty()
        val s = Normalizer.normalize(if (i.isDir) "d|$up/${i.name}" else "f|${i.name}|${i.size}", Normalizer.Form.NFC)
        return MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    }

    fun write(l: List<Mark>) = l.joinToString("\n", "$HEAD\n") { "${it.key} ${it.page} ${it.pages} ${it.opened}" }
    /** 잘리거나 모르는 줄은 건너뛴다 */
    fun read(s: String): List<Mark> = s.lines().let { l -> if (l.first().trim() != HEAD) emptyList() else l.drop(1).mapNotNull { r ->
        val p = r.trim().split(' ')
        if (p.size != 4) null else Mark(p[0], p[1].toIntOrNull() ?: return@mapNotNull null, p[2].toIntOrNull() ?: return@mapNotNull null, p[3].toLongOrNull() ?: return@mapNotNull null).takeIf { it.page >= 0 && it.pages > 0 }
    } }
    fun newest(l: List<Mark>): Map<String, Mark> = HashMap<String, Mark>().apply { l.forEach { m -> if ((get(m.key)?.opened ?: -1) < m.opened) put(m.key, m) } }

    private fun dir(folder: String) = Paths.child(folder, DIR)
    fun pull(b: Backend, folder: String, id: String): List<Mark> {
        if (b.stat(dir(folder)) == null) return emptyList()
        return b.list(dir(folder)).filter { !it.isDir && it.name.endsWith(".txt") && it.name != "$id.txt" && it.size < 1 shl 20 }
            // 다른 기기가 마침 바꾸는 중이면 다음 번에 읽는다
            .flatMap { i -> try { read(b.open(i.uri).use { it.readBytes() }.decodeToString()) } catch (_: java.io.IOException) { emptyList() } }
    }
    fun push(b: Backend, folder: String, id: String, mine: List<Mark>) {
        val d = dir(folder)
        if (b.stat(d) == null) try { b.mkdir(d) } catch (e: Exception) { if (b.stat(d) == null) throw e }
        val to = Paths.child(d, "$id.txt"); val tmp = Paths.child(d, "$id.tmp")
        // 쓰다가 끊겨도 이전 파일이 남도록 다 쓴 다음에 바꾼다
        b.stat(tmp)?.let(b::delete)
        b.create(tmp).use { it.write(write(mine).toByteArray()) }
        b.stat(to)?.let(b::delete)
        b.rename(Item(tmp, "$id.tmp", false), to)
    }

    // ---- 실행 ----

    /** 다른 기기에서 새 위치를 받을 때마다 올라간다 */
    var revision by mutableIntStateOf(0)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var running by mutableStateOf(false)
        private set
    @Volatile var dirty = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val one = Mutex()
    private var last = 0L
    private var sent: Pair<String, String>? = null

    val on get() = Prefs.syncFolder.isNotEmpty()

    /** 조용히 맞춘다. 서버에 못 닿아도 읽는 데는 지장이 없으므로 알리지 않고 설정 화면에만 적어 둔다. */
    fun soon() { if (on && (dirty || System.currentTimeMillis() - last > 15_000)) scope.launch { runCatching { now() } } }

    suspend fun now() = withContext(Dispatchers.IO) { one.withLock {
        val folder = Prefs.syncFolder
        if (folder.isEmpty()) return@withLock
        running = true
        try {
            if (Prefs.syncId.isEmpty()) Prefs.syncId = java.util.UUID.randomUUID().toString().take(8)
            val b = Vfs.of(folder)
            val changed = Db.receive(newest(pull(b, folder, Prefs.syncId)).values)
            dirty = false
            val mine = Db.marks(MAX); val text = write(mine)
            if (sent != folder to text) try { push(b, folder, Prefs.syncId, mine); sent = folder to text } catch (e: Exception) { dirty = true; throw e }
            last = System.currentTimeMillis(); Prefs.syncAt = "$last"; error = null
            if (changed) revision++
        } catch (e: Exception) { if (e !is CancellationException) error = com.gemi.viewer.ui.message(e); throw e }
        finally { running = false }
    } }
}
