package com.gemi.viewer.ui

import android.app.Application
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gemi.viewer.data.Authors
import com.gemi.viewer.data.Db
import com.gemi.viewer.data.Natural
import com.gemi.viewer.data.Prefs
import com.gemi.viewer.data.Progress
import com.gemi.viewer.data.Redact
import com.gemi.viewer.data.Report
import com.gemi.viewer.storage.FileJob
import com.gemi.viewer.storage.Item
import com.gemi.viewer.storage.Kind
import com.gemi.viewer.storage.Paths
import com.gemi.viewer.storage.Vfs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    /** uri 가 null 이면 책장 첫 화면 */
    data class Shelf(val uri: String?) : Screen
    data class Files(val uri: String) : Screen
    data object Authors : Screen
    data class Author(val name: String) : Screen
    data object Network : Screen
    data object History : Screen
    data object Bookmarks : Screen
    data object Settings : Screen
    data object More : Screen
    data object Reports : Screen
    data object Controls : Screen
    data class Viewer(val item: Item, val page: Int? = null) : Screen
    data class Text(val item: Item, val line: Int? = null) : Screen
}

data class Clip(val items: List<Item>, val move: Boolean)
class Job(val title: String) {
    var name by mutableStateOf("")
    var bytes by mutableStateOf(0L)
    @Volatile var cancelled = false
}

class AppState(app: Application) : AndroidViewModel(app) {
    val stack = mutableStateListOf<Screen>(Screen.Shelf(null))
    var clip by mutableStateOf<Clip?>(null)
    var job by mutableStateOf<Job?>(null)
    /** 파일이 바뀔 때마다 올라가서 목록을 다시 읽게 한다 */
    var revision by mutableIntStateOf(0)
    /** 뷰어가 떠 있을 때 버튼을 받는다: (키 코드, 누르고 있는 중인지) */
    var keyHandler: ((Int, Boolean) -> Boolean)? = null
    /** 메뉴가 열려 있으면 십자키로 메뉴 안을 움직일 수 있게 버튼을 넘긴다 */
    var padPass = false
    /** 키 설정에서 연결할 키를 기다리는 중 */
    var capturing = false
    /** 오른쪽 스틱 기울기 */
    var stick by mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)
    var askPermission: () -> Unit = {}
    /** 최근에 본 폴더 목록. 돌아왔을 때 기다리지 않게 먼저 보여준다. */
    val listings = android.util.LruCache<String, List<Item>>(40)
    /** 이번 실행에서 작가 목록을 이미 새로 만들었는지 */
    var scanned = false

    init {
        when (Prefs.startScreen) {
            "files" -> stack[0] = Screen.Files(lastLocalFolder())
            "authors" -> stack[0] = Screen.Authors
            // 열자마자 앱이 죽는 책이면 되풀이하지 않는다
            "last" -> if (!Report.unseen) Db.history(1).firstOrNull()?.let { stack += viewer(it.item) }
        }
    }

    /** 책장 작가순에 쓰는 파일별 작가. 화면을 다시 열 때 순서가 흔들리지 않게 남겨 둔다. */
    var authors by mutableStateOf<Map<String, String>>(emptyMap())
    /** 책장 거르기: 0 전체, 1 안 읽음, 2 읽는 중, 3 다 읽음. 책이 사라진 것으로 오해하지 않게 앱을 켤 때마다 전체로 돌아간다. */
    var readFilter by mutableIntStateOf(0)
    val screen get() = stack.last()
    fun go(s: Screen) { stack += s }
    fun reset(s: Screen) { stack.clear(); stack += s }
    fun replace(s: Screen) { stack[stack.lastIndex] = s }
    fun lastLocalFolder() = Prefs.lastFolder.takeIf { !Paths.isNetwork(it) && java.io.File(it).isDirectory } ?: INTERNAL

    private fun parent(): Screen? = when (val s = stack.last()) {
        is Screen.Files -> if (s.uri == volumeOf(s.uri)) null else Paths.parent(s.uri)?.let { Screen.Files(it) }
        is Screen.Shelf -> if (s.uri == null) null else Screen.Shelf(null)
        else -> null
    }
    val canGoBack get() = stack.size > 1 || parent() != null
    fun goBack(): Boolean = back() || parent()?.let { replace(it); true } == true
    fun back(): Boolean { if (stack.size < 2) return false; stack.removeAt(stack.lastIndex); return true }

    private fun viewer(i: Item) = if (i.kind == Kind.TEXT) Screen.Text(i) else Screen.Viewer(i)
    fun read(i: Item, page: Int? = null) = go(if (i.kind == Kind.TEXT) Screen.Text(i, page) else Screen.Viewer(i, page))

    /** L1, R1 으로 아래쪽 탭 옮기기 */
    fun shiftTab(d: Int) {
        val roots = listOf(Screen.Shelf(null), Screen.Authors, Screen.Files(lastLocalFolder()), Screen.Network, Screen.More)
        val at = roots.indexOfFirst { it::class == stack.first()::class }
        reset(roots[(at + d).mod(roots.size)])
    }
    fun work(f: suspend () -> Unit) = viewModelScope.launch { f() }

    fun toast(s: String) = Toast.makeText(getApplication(), s, Toast.LENGTH_SHORT).show()

    fun io(done: String? = null, what: String = "파일 작업", items: List<Item> = emptyList(), f: () -> Unit) = viewModelScope.launch {
        try { withContext(Dispatchers.IO) { f() }; done?.let(::toast) } catch (e: Exception) { toast(failed(what, e, items)) }
        revision++
    }

    fun paste(dest: String, clipped: Clip? = clip) {
        val c = clipped ?: return
        if (job != null) return toast("다른 작업이 진행 중입니다")
        val j = Job(if (c.move) "이동 중" else "복사 중")
        job = j
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    FileJob({ j.cancelled }) { n, b -> j.name = n; j.bytes = b }.run(c.items, dest, c.move) { from, to -> Db.moved(from, to) }
                }
                toast(if (c.move) "이동했습니다" else "복사했습니다")
                if (clip == c) clip = null
            } catch (e: Exception) { toast(failed(if (c.move) "이동" else "복사", e, c.items + Item(dest, "", true))) }
            job = null
            revision++
        }
    }

    /** 네트워크 파일을 폰의 Download/GemiViewer 로 받는다 */
    fun download(items: List<Item>) {
        val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "GemiViewer")
        if (!dir.isDirectory && !dir.mkdirs()) return toast("다운로드 폴더를 만들 수 없습니다")
        paste(dir.path, Clip(items, false))
    }

    fun rename(i: Item, name: String) = io(null, "이름 변경", listOf(i, Item(name, name, i.isDir))) {
        require(Paths.validName(name)) { "쓸 수 없는 이름입니다" }
        val to = Paths.child(Paths.parent(i.uri)!!, name)
        Vfs.of(i.uri).rename(i, to)
        Db.moved(i.uri, to)
    }

    fun mkdir(dir: String, name: String) = io(null, "새 폴더", listOf(Item(Paths.child(dir, name), name, true))) {
        require(Paths.validName(name)) { "쓸 수 없는 이름입니다" }
        Vfs.of(dir).mkdir(Paths.child(dir, name))
    }

    fun delete(items: List<Item>) = io("삭제했습니다", "삭제", items) { items.forEach { Vfs.of(it.uri).delete(it); Db.deleted(it.uri) } }
}

const val INTERNAL = "/storage/emulated/0"

/** 이 위치가 속한 저장소의 맨 위: 내장 저장소, SD 카드, 서버 */
fun volumeOf(uri: String) = when {
    Paths.isNetwork(uri) -> Paths.root(uri)
    Paths.isInside(uri, INTERNAL) -> INTERNAL
    uri.startsWith("/storage/") -> uri.split('/').take(3).joinToString("/")
    else -> "/"
}

fun volumes(c: android.content.Context): List<String> =
    c.getExternalFilesDirs(null).mapNotNull { it?.path?.substringBefore("/Android/") }.distinct()

fun storageAllowed(c: android.content.Context) =
    if (android.os.Build.VERSION.SDK_INT >= 30) android.os.Environment.isExternalStorageManager()
    else c.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

fun message(e: Throwable): String = when (e) {
    is jcifs.smb.SmbAuthException -> "로그인에 실패했습니다"
    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException -> "서버에 연결할 수 없습니다"
    is OutOfMemoryError -> "메모리가 부족합니다"
    is java.io.EOFException, is javax.net.ssl.SSLException -> "서버와 연결이 끊겼습니다"
    // jcifs 는 연결 실패를 자기 예외로 감싸서 던진다
    is jcifs.smb.SmbException -> generateSequence(e.cause) { it.cause }.take(8).firstOrNull { it is java.net.UnknownHostException || it is java.net.ConnectException || it is java.net.NoRouteToHostException || it is java.net.SocketTimeoutException }
        ?.let { "서버에 연결할 수 없습니다" } ?: e.message ?: "SMB 오류"
    else -> if (e.message?.startsWith("unexpected end of stream") == true) "서버와 연결이 끊겼습니다" else e.message ?: e.javaClass.simpleName
}

/** 오류를 로그에 남기고 화면에 보여줄 문구를 돌려준다 */
fun failed(what: String, e: Throwable, items: List<Item>, secrets: List<String> = emptyList()): String {
    val kinds = items.map { i -> (if (i.isDir) "폴더" else i.ext.ifEmpty { "파일" }) + if (Paths.isNetwork(i.uri)) " " + i.uri.substringBefore(':') else "" }.distinct().take(4)
    Report.error(what + if (kinds.isEmpty()) "" else kinds.joinToString(", ", " (", ")"), e, items.flatMap { Redact.parts(it.uri) }, secrets)
    return message(e)
}
fun failed(what: String, e: Throwable, item: Item) = failed(what, e, listOf(item))

/** authors 를 주면 작가순으로 늘어놓는다 */
fun arrange(list: List<Item>, authors: Map<String, String>? = null): List<Item> {
    val by: Comparator<Item> = when (Prefs.sort) {
        "date" -> compareBy<Item> { it.time }.thenBy(Natural) { it.name }
        "size" -> compareBy<Item> { it.size }.thenBy(Natural) { it.name }
        else -> compareBy(Natural) { it.name }
    }
    val c = if (authors != null) Authors.order({ authors[it.uri] }, { it.name }, Prefs.sortDesc) else if (Prefs.sortDesc) by.reversed() else by
    return list.filter { Prefs.showHidden || !it.name.startsWith(".") }
        .sortedWith(if (Prefs.foldersFirst) compareByDescending<Item> { it.isDir }.then(c) else c)
}

/** 1 안 읽음, 2 읽는 중, 3 다 읽음. 두 쪽 보기에서는 마지막 두 쪽의 앞쪽이 저장된다. */
fun readState(p: Progress?) = if (p == null) 1 else if (p.page >= p.pages - 1 || (p.pages > 3 && p.page == p.pages - 2)) 3 else 2

/** 거르기. 폴더는 안에 해당하는 책이 있으면 남기고, 읽지 않은 책이 있는지는 열어 봐야 알므로 안 읽음에서는 늘 남긴다. */
fun byState(list: List<Item>, f: Int, progress: Map<String, Progress>): List<Item> {
    if (f == 0) return list
    val hits = progress.values.filter { readState(it) == f }.map { it.item.uri }
    return list.filter { i -> val p = progress[i.uri]; if (i.isDir && p == null) f == 1 || hits.any { Paths.isInside(it, i.uri) } else readState(p) == f }
}

/** 목록에 있는 책들의 읽은 위치. 이 기기에서 연 적이 없어도 다른 기기에서 읽었으면 보여준다. */
fun progressFor(list: List<Item>): Map<String, Progress> {
    val out = HashMap(Db.history(2000).associateBy { it.item.uri })
    val r = Db.remote()
    if (r.isNotEmpty()) for (i in list) if (i.uri !in out) r[com.gemi.viewer.data.Sync.key(i)]?.let { out[i.uri] = com.gemi.viewer.data.Progress(i, it.page, it.pages, it.opened) }
    return out
}

fun size(b: Long) = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.1f MB".format(b / 1048576.0)
    else -> "${(b + 1023) / 1024} KB"
}
