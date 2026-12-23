@file:OptIn(ExperimentalMaterial3Api::class)
package com.gemi.viewer.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.gemi.viewer.R
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gemi.viewer.data.Act
import com.gemi.viewer.data.Authors
import com.gemi.viewer.data.Touch
import com.gemi.viewer.data.Db
import com.gemi.viewer.data.Prefs
import com.gemi.viewer.data.Redact
import com.gemi.viewer.data.Report
import com.gemi.viewer.storage.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun Page(app: AppState, title: String, actions: @Composable RowScope.() -> Unit = {}, fab: @Composable () -> Unit = {}, body: @Composable (Modifier) -> Unit) =
    Scaffold(topBar = {
        TopAppBar({ Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, actions = actions,
            navigationIcon = { if (app.canGoBack) IconButton({ app.goBack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로") } })
    }, floatingActionButton = fab) { body(Modifier.padding(it).fillMaxSize()) }

@Composable
private fun Pill(t: String) = Text(t, Modifier.padding(horizontal = 6.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape).padding(10.dp, 3.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)

@Composable
fun Logo(size: Dp) = Box(Modifier.size(size).background(Color(0xFFFFDCE6), RoundedCornerShape(size * .28f)), Alignment.Center) { Image(painterResource(R.drawable.ic_fg), null, Modifier.fillMaxSize().scale(1.3f)) }

// ---------- 더보기 ----------

@Composable
fun MoreScreen(app: AppState) = Page(app, "더보기") { m ->
    val c = LocalContext.current
    var last by remember { mutableStateOf<com.gemi.viewer.data.Progress?>(null) }
    LaunchedEffect(Unit) { last = withContext(Dispatchers.IO) { Db.history(1).firstOrNull() } }
    Column(m.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.padding(4.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo(64.dp)
            Column(Modifier.padding(start = 16.dp)) {
                Text("Gemi Viewer", style = MaterialTheme.typography.titleLarge)
                Text("버전 ${remember { c.packageManager.getPackageInfo(c.packageName, 0).versionName }}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        last?.let { p -> Group("이어서 보기") { BookRow(p.item, p.item.name, "${p.page + 1}/${p.pages}", p, Modifier.clickable { app.read(p.item) }) } }
        Group(null) {
            entry("히스토리", Icons.Rounded.History) { app.go(Screen.History) }
            entry("북마크", Icons.Rounded.Bookmarks) { app.go(Screen.Bookmarks) }
            entry("설정", Icons.Rounded.Settings) { app.go(Screen.Settings) }
            entry("터치 · 키 설정", Icons.Rounded.SportsEsports) { app.go(Screen.Controls) }
        }
        val logs = remember(Report.revision) { Report.count() }
        Group(null) { entry("오류 로그", Icons.Rounded.BugReport, if (logs > 0) "${logs}건" else null) { app.go(Screen.Reports) }
            entry("업데이트 확인", Icons.Rounded.SystemUpdate, com.gemi.viewer.data.Update.latest?.version) { if (com.gemi.viewer.data.Update.latest != null) com.gemi.viewer.data.Update.show = true else app.checkUpdate() } }
    }
}

@Composable
private fun entry(t: String, i: androidx.compose.ui.graphics.vector.ImageVector, badge: String? = null, f: () -> Unit) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = f).padding(12.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(i, null, tint = MaterialTheme.colorScheme.primary)
    Text(t, Modifier.weight(1f).padding(horizontal = 16.dp))
    badge?.let { Pill(it) }
    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
}

@Composable
fun Group(title: String?, pad: Dp = 6.dp, body: @Composable ColumnScope.() -> Unit) = Column {
    if (title != null) Text(title, Modifier.padding(8.dp, 8.dp, 8.dp, 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) { Column(Modifier.fillMaxWidth().padding(pad), content = body) }
}

// ---------- 오류 로그 ----------

@Composable
fun ReportsScreen(app: AppState) {
    val c = LocalContext.current
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    var list by remember { mutableStateOf<List<Report.Entry>?>(null) }
    var open by remember { mutableStateOf<String?>(null) }
    var clear by remember { mutableStateOf(false) }
    LaunchedEffect(Report.revision) { list = withContext(Dispatchers.IO) { Report.list() } }
    LaunchedEffect(Unit) { Report.seen() }
    fun send(e: Report.Entry) {
        val (url, short) = Redact.issue("[오류] ${e.title}: ${e.cause.substringBefore(": ").substringAfterLast('.')}", e.text)
        if (short) { clip.setText(androidx.compose.ui.text.AnnotatedString(e.text)); app.toast("로그가 길어 줄였습니다. 전체 내용은 복사해 뒀습니다") }
        try { c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
        catch (_: android.content.ActivityNotFoundException) { app.toast("브라우저가 없습니다") }
    }
    Page(app, "오류 로그", { if (!list.isNullOrEmpty()) IconButton({ clear = true }) { Icon(Icons.Rounded.DeleteSweep, "모두 지우기") } }) { m ->
        LazyColumn(m, contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text(if (list?.isEmpty() == true) "저장된 오류가 없습니다" else "파일 이름, 경로, 서버 주소와 계정은 가리고 저장합니다. 보내기를 누르기 전에는 폰 밖으로 나가지 않습니다.",
                Modifier.padding(8.dp, 4.dp), fontSize = 13.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(list.orEmpty(), { it.file.name }) { e ->
                val on = open == e.file.name
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().clickable { open = if (on) null else e.file.name }.padding(16.dp, 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (e.crash) Icons.Rounded.Dangerous else Icons.Rounded.ErrorOutline, null, tint = if (e.crash) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                                Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(e.time)), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(if (on) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.outline)
                        }
                        if (on) {
                            Text(e.text, Modifier.padding(top = 12.dp).heightIn(max = 320.dp).verticalScroll(rememberScrollState()), fontSize = 11.sp, lineHeight = 16.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                            Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.End, Alignment.CenterVertically) {
                                TextButton({ Report.delete(listOf(e)) }) { Text("지우기") }
                                TextButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(e.text)) }) { Text("복사") }
                                Button({ send(e) }, Modifier.padding(start = 8.dp)) { Text("깃헙에 보내기") }
                            }
                        }
                    }
                }
            }
        }
    }
    if (clear) AlertDialog({ clear = false }, title = { Text("오류 로그를 모두 지울까요?") },
        confirmButton = { TextButton({ Report.delete(list.orEmpty()); clear = false }) { Text("지우기") } }, dismissButton = { TextButton({ clear = false }) { Text("취소") } })
}

// ---------- 작가별 ----------

/** 책장 폴더들을 훑어 책 목록을 만든다. 이미지가 든 폴더도 책 한 권으로 친다. */
private fun scan(root: String, found: (Int) -> Unit, stopped: () -> Boolean): List<Item> {
    val out = ArrayList<Item>()
    fun walk(dir: Item, depth: Int) {
        if (stopped() || depth > 8) return
        val list = try { Vfs.of(dir.uri).list(dir.uri) } catch (e: Exception) { if (depth == 0) throw e; return }
        if (depth > 0 && list.any { it.kind == Kind.IMAGE }) out += dir
        out += list.filter { it.kind == Kind.ARCHIVE || it.kind == Kind.PDF || it.kind == Kind.TEXT }
        found(out.size)
        list.filter { it.isDir && !it.name.startsWith(".") && !it.name.endsWith("$") }.forEach { walk(it, depth + 1) }
    }
    walk(Item(root, Paths.name(root), true), 0)
    return out
}

private fun groups(): Map<String, List<Item>> {
    val o = Db.authorOverrides()
    // 제목순으로 두어 첫 권이 표지가 되게 한다
    return Authors.group(Db.books().distinctBy { it.uri }.sortedWith(compareBy(com.gemi.viewer.data.Natural) { it.name }), { it.name }, { Paths.parent(it.uri)?.let(Paths::name) }, { o[it.uri] })
}

/** 파일마다 작가 한 명. 여럿이면 처음 적힌 이름을 쓴다. 작가 탭과 같은 결과가 나오도록 책장 전체를 함께 본다. */
internal fun authorsOf(list: List<Item>): Map<String, String> {
    val o = Db.authorOverrides(); val all = (list + Db.books()).distinctBy { it.uri }; val want = list.mapTo(HashSet()) { it.uri }
    return Authors.names(all, { it.name }, { Paths.parent(it.uri)?.let(Paths::name) }, { o[it.uri] }).mapIndexedNotNull { i, n -> if (all[i].uri in want && n.isNotEmpty()) all[i].uri to n[0] else null }.toMap()
}

/** 작가 즐겨찾기 */
@Composable
private fun Star(name: String, on: Boolean, changed: (Set<String>) -> Unit) = IconButton({ Db.setFav(name, !on); changed(Db.favs()) }) {
    Icon(if (on) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (on) "즐겨찾기 해제" else "즐겨찾기", tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
}

@Composable
fun AuthorsScreen(app: AppState) {
    var data by remember { mutableStateOf<Map<String, List<Item>>?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var favs by remember { mutableStateOf(emptySet<String>()) }
    val byCount = Prefs.authorSort == "count"
    val scope = rememberCoroutineScope()
    val stop = remember { java.util.concurrent.atomic.AtomicBoolean() }
    DisposableEffect(Unit) { onDispose { stop.set(true) } }
    fun rescan() {
        if (status != null) return
        status = "찾는 중…"; stop.set(false)
        scope.launch {
            val failed = ArrayList<String>()
            withContext(Dispatchers.IO) {
                for (root in Db.shelf()) try {
                    val r = scan(root, { status = "${Vfs.display(root)}: ${it}권" }) { stop.get() }
                    if (!stop.get()) Db.replaceBooks(root, r)
                } catch (e: Exception) { failed += Vfs.display(root) + ": " + failed("작가 찾기", e, Item(root, "", true)) }
            }
            data = withContext(Dispatchers.IO) { groups() }
            status = null
            if (failed.isNotEmpty()) app.toast(failed.joinToString("\n"))
        }
    }
    LaunchedEffect(app.revision) {
        withContext(Dispatchers.IO) { groups() to Db.favs() }.let { (g, f) -> data = g; favs = f }
        // 앱을 켜고 처음 들어오면 새로 생기거나 사라진 책을 반영한다
        if (!app.scanned && Db.shelf().isNotEmpty()) { app.scanned = true; rescan() }
    }
    Page(app, "작가", actions = {
        IconButton(::rescan, enabled = status == null) { Icon(Icons.Rounded.Refresh, "다시 찾기") }
    }) { m ->
        Column(m) {
            status?.let { LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp)); Text(it, Modifier.padding(20.dp, 6.dp), fontSize = 12.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            SearchField(query, "작가 검색", Modifier.fillMaxWidth().padding(16.dp, 4.dp)) { query = it }
            val list = remember(data, query, byCount, Prefs.authorDesc, favs) { Authors.sort(data.orEmpty().entries.filter { it.key.contains(query.trim(), true) }, byCount, Prefs.authorDesc, favs) }
            val state = rememberLazyListState()
            Row(Modifier.fillMaxWidth().padding(20.dp, 0.dp, 8.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${list.size}명", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                // 개수순은 많은 쪽부터 보는 것이 자연스럽다
                SortMenu(listOf("name" to "이름순", "count" to "작품 개수순"), Prefs.authorSort, Prefs.authorDesc, { k -> if (k != Prefs.authorSort) { Prefs.authorSort = k; Prefs.authorDesc = k == "count"; state.requestScrollToItem(0) } }) { Prefs.authorDesc = !Prefs.authorDesc; state.requestScrollToItem(0) }
            }
            if (data != null && list.isEmpty() && status == null) Empty(Icons.Rounded.PersonSearch, if (Db.shelf().isEmpty()) "먼저 책장에 폴더를 추가하세요" else "제목에서 작가를 찾지 못했습니다\n예: [작가] 제목.zip")
            LazyColumn(state = state, contentPadding = PaddingValues(8.dp, 8.dp, 8.dp, 24.dp)) {
                items(list, key = { it.key }) { (name, books) -> BookRow(books.first(), name, books.first().name, null, Modifier.clickable { app.go(Screen.Author(name)) }) { Pill("${books.size}권"); Star(name, Authors.key(name) in favs) { favs = it } } }
            }
        }
    }
}

@Composable
fun AuthorScreen(app: AppState, name: String) {
    var list by remember { mutableStateOf<List<Item>>(emptyList()) }
    var progress by remember { mutableStateOf(emptyMap<String, com.gemi.viewer.data.Progress>()) }
    var favs by remember { mutableStateOf(emptySet<String>()) }
    val picked = remember { mutableStateMapOf<String, Item>() }
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    LaunchedEffect(app.revision) { withContext(Dispatchers.IO) { list = groups().entries.firstOrNull { Authors.key(it.key) == Authors.key(name) }?.value.orEmpty(); progress = progressFor(list); favs = Db.favs() } }
    BackHandler(picked.isNotEmpty()) { picked.clear() }
    val sorted = remember(list, Prefs.sort, Prefs.sortDesc, app.readFilter, progress) { byState(arrange(list), app.readFilter, progress) }
    Scaffold(topBar = {
        if (picked.isNotEmpty()) SelectionBar(app, picked, sorted, null) { dialog = it }
        else TopAppBar(actions = { Star(name, Authors.key(name) in favs) { favs = it } }, title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, navigationIcon = { IconButton({ app.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로") } })
    }) { p ->
        Column(Modifier.padding(p)) {
            SortBar(Prefs.shelfView, sorted.size, filter = app) { Prefs.shelfView = it }
            ItemGrid(sorted, Prefs.shelfView, Prefs.woodShelf && Prefs.shelfView > 0, rememberLazyGridState(), picked.keys, progress,
                { if (picked.isEmpty()) app.read(it) else if (picked.remove(it.uri) == null) picked[it.uri] = it }, { picked[it.uri] = it })
        }
    }
    dialog?.let { Dialogs(app, it, { picked.clear() }) { dialog = null } }
}

// ---------- 네트워크 ----------

@Composable
fun NetworkScreen(app: AppState) {
    var list by remember { mutableStateOf(Db.servers()) }
    var edit by remember { mutableStateOf<Server?>(null) }
    var remove by remember { mutableStateOf<Server?>(null) }
    Page(app, "네트워크", fab = { ExtendedFloatingActionButton({ edit = Server(0, "smb", "", "") }) { Icon(Icons.Rounded.Add, null); Text(" 서버 추가") } }) { m ->
        if (list.isEmpty()) Box(m) { Empty(Icons.Rounded.Dns, "SMB(윈도우 공유, NAS)나 WebDAV 서버를 추가하세요") }
        LazyColumn(m, contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.id }) { s ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).clickable { app.go(Screen.Files(s.uri)) }.padding(14.dp, 12.dp, 4.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp)), Alignment.Center) { Icon(if (s.type == "smb") Icons.Rounded.Dns else Icons.Rounded.Cloud, null, tint = MaterialTheme.colorScheme.primary) }
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text("${if (s.type == "smb") "SMB" else "WebDAV"} · ${s.host}${s.path}", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ edit = s }) { Icon(Icons.Rounded.Edit, "수정", Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
                    IconButton({ remove = s }) { Icon(Icons.Rounded.Delete, "삭제", Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
    edit?.let { ServerDialog(it, { edit = null }) { app.listings.evictAll(); list = Db.servers(); edit = null } }
    remove?.let { s ->
        AlertDialog({ remove = null }, title = { Text("${s.name} 연결을 지울까요?") }, text = { Text("서버의 파일은 그대로 있고, 이 앱의 연결 정보와 읽던 위치만 지워집니다.") },
            confirmButton = { TextButton({ Db.deleteServer(s); if (Paths.isInside(Prefs.syncFolder, s.uri)) Prefs.syncFolder = ""; Vfs.forget(s); app.listings.evictAll(); list = Db.servers(); remove = null }) { Text("지우기") } }, dismissButton = { TextButton({ remove = null }) { Text("취소") } })
    }
}

@Composable
private fun ServerDialog(old: Server, close: () -> Unit, saved: () -> Unit) {
    var type by remember { mutableStateOf(old.type) }
    var name by remember { mutableStateOf(old.name) }
    var host by remember { mutableStateOf(old.host) }
    var port by remember { mutableStateOf(if (old.port > 0) "${old.port}" else "") }
    var path by remember { mutableStateOf(old.path) }
    var https by remember { mutableStateOf(old.https) }
    var user by remember { mutableStateOf(old.user) }
    var pw by remember { mutableStateOf(old.password) }
    var domain by remember { mutableStateOf(old.domain) }
    var state by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun build(): Server {
        // http://주소:포트/경로 를 통째로 붙여넣어도 알아듣는다
        val m = Regex("""^(?:(https?|smb|davs?)://)?([^/:]+)(?::(\d+))?(/.*)?$""", RegexOption.IGNORE_CASE).find(host.trim())
        val scheme = m?.groupValues?.get(1)?.lowercase().orEmpty()
        val h = m?.groupValues?.get(2) ?: host.trim()
        return Server(old.id, type, name.ifBlank { h }.trim(), h, m?.groupValues?.get(3)?.toIntOrNull() ?: port.toIntOrNull() ?: 0,
            path.ifBlank { if (type == "dav") m?.groupValues?.get(4).orEmpty() else "" }, https || scheme == "https" || scheme == "davs", domain.trim(), user.trim(), pw)
    }
    AlertDialog(close, title = { Text(if (old.id == 0L) "서버 추가" else "서버 수정") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("smb" to "SMB", "dav" to "WebDAV").forEach { (k, t) -> FilterChip(type == k, { if (old.id == 0L) type = k }, { Text(t) }) } }
            @Composable fun field(v: String, l: String, secret: Boolean = false, f: (String) -> Unit) = OutlinedTextField(v, f, label = { Text(l) }, singleLine = true, visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
            field(host, "주소 (예: 192.168.0.10)") { host = it }
            field(name, "표시 이름 (선택)") { name = it }
            field(user, "사용자 이름") { user = it }
            field(pw, "비밀번호", true) { pw = it }
            field(port, "포트 (비우면 기본값)") { port = it.filter(Char::isDigit) }
            if (type == "dav") { field(path, "경로 (예: /dav)") { path = it }; Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(https, { https = it }); Text("HTTPS 사용") } }
            else field(domain, "도메인 (선택)") { domain = it }
            state?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        }
    }, confirmButton = {
        TextButton(enabled = host.isNotBlank() && state != "연결 확인 중…", onClick = {
            state = "연결 확인 중…"
            scope.launch {
                val s = build()
                state = withContext(Dispatchers.IO) {
                    try { (if (s.type == "smb") SmbBackend(s) else DavBackend(s)).list(s.uri); Db.save(s); Vfs.forget(s); Report.refreshServers(); null }
                    catch (e: Exception) { failed("서버 연결 (${s.type})", e, emptyList(), listOf(s.host, s.user, s.password, s.domain, s.name) + Redact.parts(s.path)) }
                }
                if (state == null) saved()
            }
        }) { Text("연결") }
    }, dismissButton = { TextButton(close) { Text("취소") } })
}

// ---------- 히스토리, 북마크 ----------

private fun time(t: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(t))

@Composable
fun HistoryScreen(app: AppState) {
    var list by remember { mutableStateOf(Db.history()) }
    var ask by remember { mutableStateOf(false) }
    Page(app, "히스토리", actions = { IconButton({ ask = true }, enabled = list.isNotEmpty()) { Icon(Icons.Rounded.DeleteSweep, "모두 지우기") } }) { m ->
        if (list.isEmpty()) Box(m) { Empty(Icons.Rounded.History, "아직 읽은 책이 없습니다") }
        LazyColumn(m, contentPadding = PaddingValues(8.dp, 0.dp, 8.dp, 24.dp)) {
            items(list, key = { it.item.uri }) { p ->
                BookRow(p.item, p.item.name, "${p.page + 1}/${p.pages}  ·  ${time(p.opened)}", p, Modifier.clickable { app.read(p.item) }) { IconButton({ Db.forgetProgress(p.item); list = Db.history() }) { Icon(Icons.Rounded.Close, "지우기", Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant) } }
            }
        }
    }
    if (ask) AlertDialog({ ask = false }, title = { Text("히스토리를 모두 지울까요?") }, text = { Text("읽던 위치도 함께 지워집니다.") }, confirmButton = { TextButton({ Db.clearHistory(); list = emptyList(); ask = false }) { Text("지우기") } }, dismissButton = { TextButton({ ask = false }) { Text("취소") } })
}

@Composable
fun BookmarksScreen(app: AppState) {
    var list by remember { mutableStateOf(Db.bookmarks()) }
    Page(app, "북마크") { m ->
        if (list.isEmpty()) Box(m) { Empty(Icons.Rounded.Bookmarks, "뷰어 위쪽 북마크 버튼으로 추가할 수 있습니다") }
        LazyColumn(m, contentPadding = PaddingValues(8.dp, 0.dp, 8.dp, 24.dp)) {
            items(list, key = { it.id }) { b ->
                BookRow(b.item, b.item.name, "${b.page + 1}쪽  ·  ${time(b.created)}", null, Modifier.clickable { app.read(b.item, b.page) }) { IconButton({ Db.removeBookmark(b.id); list = Db.bookmarks() }) { Icon(Icons.Rounded.Close, "지우기", Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant) } }
            }
        }
    }
}

// ---------- 텍스트 ----------

private fun decode(b: ByteArray): String {
    fun u(i: Int) = b.getOrNull(i)?.toInt()?.and(0xFF) ?: -1
    if (u(0) == 0xEF && u(1) == 0xBB && u(2) == 0xBF) return String(b, 3, b.size - 3)
    if (u(0) == 0xFF && u(1) == 0xFE) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
    if (u(0) == 0xFE && u(1) == 0xFF) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
    return try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString() } catch (e: java.nio.charset.CharacterCodingException) { String(b, charset("x-windows-949")) }
}

@Composable
fun TextScreen(app: AppState, item: Item, start: Int?) {
    var lines by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var bars by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    var now by remember { mutableStateOf<(() -> Int)?>(null) }
    // 스크롤이 멈추기 전에 나가도 보던 자리를 남긴다
    DisposableEffect(item.uri) { onDispose { val f = now; val n = lines?.size; if (f != null && n != null) runCatching { Db.saveProgress(item, f(), n) } } }
    LaunchedEffect(item.uri) {
        try {
            val (l, at) = withContext(Dispatchers.IO) {
                if (item.ext != "epub" && item.size > 40L shl 20) throw StorageException("40MB보다 큰 텍스트는 열 수 없습니다")
                (if (item.ext == "epub") com.gemi.viewer.book.Epub.lines(item) ?: throw StorageException("글자를 찾지 못했습니다") else decode(Vfs.of(item.uri).open(item.uri).use { it.readBytes() }).lines()) to (start ?: if (Prefs.alwaysFirst) 0 else Db.progressOf(item)?.page ?: 0)
            }
            lines = l
            list.scrollToItem(at.coerceIn(l.indices))
            // 끝까지 내리면 다 읽은 것으로 남긴다
            now = { if (list.canScrollForward) list.firstVisibleItemIndex else l.lastIndex }
            snapshotFlow { now!!() }.collectLatest { delay(300); withContext(Dispatchers.IO) { Db.saveProgress(item, it, l.size) } }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = failed("텍스트 열기", e, item) }
    }
    ViewerWindow()
    val turning = rememberCoroutineScope()
    fun by(d: Float) { turning.launch { val px = d * list.layoutInfo.viewportSize.height * Prefs.scrollPart / 100f; if (Prefs.animatePage) list.animateScrollBy(px) else list.scrollBy(px) } }
    fun run(a: Act) { when (a) {
        Act.NEXT, Act.DOWN -> by(1f); Act.PREV, Act.UP -> by(-1f)
        Act.FWD5 -> by(5f); Act.BACK5 -> by(-5f); Act.FWD10 -> by(10f); Act.BACK10 -> by(-10f)
        Act.FIRST -> turning.launch { list.scrollToItem(0) }; Act.LAST -> turning.launch { list.scrollToItem((lines?.size ?: 1) - 1) }
        Act.ZOOM_IN -> Prefs.textSize = (Prefs.textSize + 1).coerceAtMost(40); Act.ZOOM_OUT -> Prefs.textSize = (Prefs.textSize - 1).coerceAtLeast(10)
        Act.BRIGHTER -> dim(5); Act.DARKER -> dim(-5)
        Act.BOOKMARK -> app.io("북마크에 추가했습니다") { Db.addBookmark(item, list.firstVisibleItemIndex) }
        Act.CLOSE -> if (bars) bars = false else app.back()
        Act.NONE -> {}
        else -> bars = !bars
    } }
    SideEffect { app.padPass = bars }
    DisposableEffect(Unit) {
        app.keyHandler = handler@{ k, repeat ->
            val a = keyAct(k) ?: return@handler false
            if (bars && k in MENU_KEYS) return@handler false
            if (!repeat || a.repeat) run(a)
            true
        }
        onDispose { app.keyHandler = null }
    }
    val (bg, fg) = when (Prefs.textTheme) { "light" -> Color.White to Color(0xFF202020); "sepia" -> Color(0xFFF4E8D0) to Color(0xFF4A3826); else -> Color(0xFF121212) to Color(0xFFC8C8C8) }
    BackHandler(bars) { bars = false }
    Box(Modifier.fillMaxSize().background(bg)) {
        LazyColumn(Modifier.fillMaxSize().onTap { o, s ->
            // 이전 책, 쪽 목록처럼 텍스트에 없는 동작은 메뉴로 대신한다
            if (bars) bars = false else run(if (Prefs.tapZones) Touch.act(false, Touch.TAP, Touch.hit(Touch.layout(false), o.x / s.width, o.y / s.height)) else Act.MENU)
        }, list, contentPadding = PaddingValues(20.dp, 40.dp)) {
            itemsIndexed(lines.orEmpty()) { _, t -> Text(t, color = fg, fontSize = Prefs.textSize.sp, lineHeight = (Prefs.textSize * Prefs.textLine / 10f).sp) }
        }
        if (lines == null) Box(Modifier.fillMaxSize(), Alignment.Center) { if (error != null) Text(error!!, color = fg) else CircularProgressIndicator() }
        if (bars) {
            TopAppBar({ Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp) }, navigationIcon = { IconButton({ app.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로") } },
                actions = { IconButton({ app.io("북마크에 추가했습니다") { Db.addBookmark(item, list.firstVisibleItemIndex) } }) { Icon(Icons.Rounded.BookmarkAdd, "북마크 추가") } })
            Surface(Modifier.align(Alignment.BottomCenter), RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.navigationBarsPadding().padding(24.dp, 16.dp, 24.dp, 12.dp)) {
                    val scope = rememberCoroutineScope()
                    val n = lines?.size ?: 1
                    Slider(list.firstVisibleItemIndex.toFloat(), { scope.launch { list.scrollToItem(it.toInt()) } }, valueRange = 0f..(n - 1).coerceAtLeast(1).toFloat())
                    Number("글자 크기", Prefs.textSize, 10..40) { Prefs.textSize = it }
                    Number("줄 간격", Prefs.textLine, 10..30) { Prefs.textLine = it }
                    Choice("테마", Prefs.textTheme, listOf("dark" to "어둡게", "light" to "밝게", "sepia" to "세피아")) { Prefs.textTheme = it }
                }
            }
        }
    }
}

private fun Modifier.onTap(f: (androidx.compose.ui.geometry.Offset, androidx.compose.ui.unit.IntSize) -> Unit) = composed {
    val now by rememberUpdatedState(f)
    pointerInput(Unit) { detectTapGestures { now(it, size) } }
}

// ---------- 설정 ----------

@Composable
fun Switch(t: String, v: Boolean, sub: String? = null, f: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { f(!v) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(t); if (sub != null) Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    androidx.compose.material3.Switch(v, f)
}

@Composable
fun Choice(t: String, v: String, l: List<Pair<String, String>>, f: (String) -> Unit) = Column(Modifier.padding(vertical = 4.dp)) {
    Text(t, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { l.forEach { (k, n) -> FilterChip(k == v, { f(k) }, { Text(n) }) } }
}

@Composable
fun Number(t: String, v: Int, r: IntRange, step: Int = 1, f: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(t, Modifier.weight(1f))
    IconButton({ f((v - step).coerceIn(r)) }) { Icon(Icons.Rounded.Remove, "줄이기") }
    Text("$v")
    IconButton({ f((v + step).coerceIn(r)) }) { Icon(Icons.Rounded.Add, "늘리기") }
}

@Composable
fun ViewerOptions(controls: () -> Unit) = Box(Modifier.verticalScroll(rememberScrollState()).padding(20.dp, 0.dp, 20.dp, 16.dp).navigationBarsPadding()) { ViewerOptionsPlain(controls) }

@Composable
private fun ViewerOptionsPlain(controls: () -> Unit) = Column(Modifier.padding(horizontal = 4.dp)) {
    FilledTonalButton(controls, Modifier.fillMaxWidth().padding(vertical = 4.dp)) { Icon(Icons.Rounded.TouchApp, null, Modifier.size(20.dp)); Text("터치 · 키 설정", Modifier.padding(start = 8.dp)) }
    Switch("책마다 보기 방식 기억", Prefs.perBook, "켜면 책을 보면서 바꾼 보기 방식, 읽기 방향, 양면, 맞춤, 여백, 회전이 그 책에만 적용됩니다") { Prefs.perBook = it }
    if (Prefs.perBook && Prefs.look?.values?.isNotEmpty() == true) TextButton({ Prefs.resetLook() }) { Text("이 책의 보기 방식을 기본값으로") }
    Choice("보기 방식", Prefs.mode, listOf("page" to "페이지", "webtoon" to "웹툰(세로 스크롤)")) { Prefs.mode = it }
    Choice("읽기 방향", if (Prefs.rtl) "r" else "l", listOf("l" to "왼쪽 → 오른쪽", "r" to "오른쪽 → 왼쪽")) { Prefs.rtl = it == "r" }
    Choice("양면 보기", Prefs.spread, listOf("off" to "끄기", "auto" to "가로일 때", "on" to "항상")) { Prefs.spread = it }
    if (Prefs.look != null) {
        Choice("이미지 회전", "${Prefs.turn}", listOf("0" to "없음", "1" to "90°", "2" to "180°", "3" to "270°")) { Prefs.turn = it.toInt() }
        Switch("이미지 좌우 반전", Prefs.flip) { Prefs.flip = it }
    }
    Choice("맞춤", Prefs.fit, listOf("screen" to "화면", "width" to "너비")) { Prefs.fit = it }
    Choice("색상 필터", Prefs.filter, listOf("none" to "없음", "gray" to "흑백", "invert" to "반전", "sepia" to "세피아")) { Prefs.filter = it }
    Choice("선명하게", "${Prefs.sharp}", listOf("0" to "끄기", "1" to "약하게", "2" to "보통", "3" to "강하게")) { Prefs.sharp = it.toInt() }
    Choice("배경", Prefs.background, listOf("black" to "검정", "gray" to "회색", "white" to "흰색")) { Prefs.background = it }
    Choice("화면 방향", Prefs.orientation, listOf("auto" to "자동", "portrait" to "세로", "landscape" to "가로")) { Prefs.orientation = it }
    Switch("여백 자동 잘라내기", Prefs.crop) { Prefs.crop = it }
    Switch("양면에서 표지는 한 장으로", Prefs.coverAlone) { Prefs.coverAlone = it }
    Switch("페이지 전환 효과", Prefs.animatePage) { Prefs.animatePage = it }
    Switch("왼쪽 가장자리를 밀어 밝기 조절", Prefs.edgeBrightness) { Prefs.edgeBrightness = it }
    if (Prefs.brightness >= 0) TextButton({ Prefs.brightness = -1 }) { Text("시스템 밝기로 되돌리기") }
    Switch("화면 켜짐 유지", Prefs.keepOn) { Prefs.keepOn = it }
    Switch("쪽 번호 표시", Prefs.showInfo) { Prefs.showInfo = it }
    Switch("시계와 배터리 표시", Prefs.showClock) { Prefs.showClock = it }
    Switch("끝나면 다음 책 열기", Prefs.autoNext) { Prefs.autoNext = it }
    Switch("항상 첫 쪽부터 보기", Prefs.alwaysFirst) { Prefs.alwaysFirst = it }
    Switch("이전 책은 마지막 쪽부터 열기", Prefs.prevAtEnd, "끄면 읽던 쪽이나 첫 쪽부터 엽니다") { Prefs.prevAtEnd = it }
    Number("블루라이트 줄이기(%)", Prefs.blueLight, 0..100, 10) { Prefs.blueLight = it }
    Number("이미지 밝기 보정", Prefs.light, -50..50, 5) { Prefs.light = it }
    Number("이미지 대비 보정", Prefs.contrast, -50..50, 5) { Prefs.contrast = it }
    Number("페이지 간격", Prefs.gap, 0..40) { Prefs.gap = it }
    Number("슬라이드쇼 간격(초)", Prefs.slideSeconds, 1..60) { Prefs.slideSeconds = it }
}

@Composable
fun SettingsScreen(app: AppState) = Page(app, "설정") { m ->
    val c = LocalContext.current
    var restore by remember { mutableStateOf<android.net.Uri?>(null) }
    val save = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")) { u ->
        if (u != null) app.io("백업했습니다", "백업") { c.contentResolver.openOutputStream(u, "wt")!!.use { it.write(com.gemi.viewer.data.Backup.export().toByteArray()) } }
    }
    val load = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { restore = it }
    restore?.let { u ->
        AlertDialog({ restore = null }, title = { Text("백업을 불러올까요?") }, text = { Text("이 기기의 설정, 책장, 읽은 위치, 북마크, 서버 목록이 백업 내용으로 바뀝니다. 서버 비밀번호는 다시 넣어야 할 수 있습니다.") },
            confirmButton = { TextButton({ restore = null; app.io("백업을 불러왔습니다", "백업 불러오기") {
                com.gemi.viewer.data.Backup.import(c.contentResolver.openInputStream(u)!!.use { it.readBytes() }.decodeToString())
                Vfs.reset(); app.listings.evictAll(); app.scanned = false; Report.refreshServers()
            } }) { Text("불러오기") } }, dismissButton = { TextButton({ restore = null }) { Text("취소") } })
    }
    Column(m.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        Group("일반", 16.dp) {
            Choice("테마", Prefs.theme, listOf("system" to "시스템", "light" to "밝게", "dark" to "어둡게")) { Prefs.theme = it }
            Choice("시작 화면", Prefs.startScreen, listOf("shelf" to "책장", "files" to "탐색기", "authors" to "작가", "last" to "읽던 책")) { Prefs.startScreen = it }
        }
        Group("책장 · 탐색기", 16.dp) {
            Switch("나무 책장", Prefs.woodShelf, "표지를 나무 선반 위에 진열합니다") { Prefs.woodShelf = it }
            Switch("폴더를 위에 정렬", Prefs.foldersFirst) { Prefs.foldersFirst = it }
            Switch("숨김 파일 표시", Prefs.showHidden) { Prefs.showHidden = it }
            Switch("확장자 표시", Prefs.showExt) { Prefs.showExt = it }
            Switch("읽은 쪽수 표시", Prefs.showCount) { Prefs.showCount = it }
            Switch("네트워크 표지 표시", Prefs.netCovers, "느린 연결이면 끄세요") { Prefs.netCovers = it }
            Number("새 책 표시 기간(일)", Prefs.newDays, 0..90) { Prefs.newDays = it }
        }
        Group("뷰어", 16.dp) { ViewerOptionsPlain { app.go(Screen.Controls) } }
        Group("폰 · 태블릿 동기화", 16.dp) { SyncSettings(app) }
        Group("업데이트", 16.dp) { UpdateSettings(app) }
        Group("보안 · 백업", 16.dp) {
            Switch("앱 잠금", Prefs.appLock, "열 때 지문이나 기기 비밀번호를 묻습니다") { on ->
                if (on && !c.getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure) app.toast("먼저 기기에 화면 잠금을 설정하세요") else Prefs.appLock = on
            }
            Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ save.launch("GemiViewer-백업.json") }) { Text("백업 저장") }
                FilledTonalButton({ load.launch(arrayOf("application/json", "application/octet-stream", "text/*")) }) { Text("백업 불러오기") }
            }
            Text("설정, 책장, 읽은 위치, 북마크, 서버 목록이 담깁니다. 비밀번호와 토큰은 넣지 않습니다.", Modifier.padding(top = 6.dp), fontSize = 12.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Group("저장 공간") { entry("네트워크 책과 표지 캐시 비우기", Icons.Rounded.CleaningServices) { app.io("캐시를 비웠습니다") { clearCache(c) } } }
        Spacer(Modifier.height(24.dp))
    }
}

private fun clearCache(c: Context) { com.gemi.viewer.book.Books.cacheDir(c).listFiles()?.forEach { it.deleteRecursively() }; @OptIn(coil.annotation.ExperimentalCoilApi::class) com.gemi.viewer.book.Images.loader.diskCache?.clear() }
