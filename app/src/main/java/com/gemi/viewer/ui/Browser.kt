@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
package com.gemi.viewer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.gemi.viewer.book.Cover
import com.gemi.viewer.book.Images
import com.gemi.viewer.book.Moving
import com.gemi.viewer.data.Authors
import com.gemi.viewer.data.Db
import com.gemi.viewer.data.Prefs
import com.gemi.viewer.data.Progress
import com.gemi.viewer.storage.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** 책장(shelf=true)과 탐색기가 함께 쓰는 화면. 어느 쪽에서든 파일 작업을 할 수 있다. */
@Composable
fun Browser(app: AppState, uri: String?, shelf: Boolean) {
    val cacheKey = uri ?: "shelf"
    var all by remember(uri) { mutableStateOf(app.listings.get(cacheKey)) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    var loading by remember(uri) { mutableStateOf(true) }
    var pulled by remember(uri) { mutableStateOf(false) }
    var query by remember(uri) { mutableStateOf<String?>(null) }
    val picked = remember(uri) { mutableStateMapOf<String, Item>() }
    var progress by remember { mutableStateOf<Map<String, Progress>>(emptyMap()) }
    var recent by remember { mutableStateOf<List<Progress>>(emptyList()) }
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val ctx = LocalContext.current

    LaunchedEffect(uri, app.revision, reload) {
        loading = true; error = null
        try {
            val (list, p, h) = withContext(Dispatchers.IO) {
                val l = if (uri != null) Vfs.of(uri).list(uri) else Db.shelf().map { Item(it, Vfs.display(it).substringAfterLast('/'), true) }
                Triple(l, progressFor(l), Db.history(12))
            }
            all = list; app.listings.put(cacheKey, list)
            progress = p; recent = h
            val now = list.mapTo(HashSet()) { it.uri }
            picked.keys.toList().forEach { if (it !in now) picked.remove(it) }
            if (!shelf && uri != null) Prefs.lastFolder = uri
        } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; error = if (uri != null && (Paths.isNetwork(uri) || storageAllowed(ctx))) failed("폴더 열기", e, Item(uri, "", true)) else message(e); all = null }
        loading = false; pulled = false
    }

    // 다른 기기의 위치를 받으면 목록은 그대로 두고 읽은 표시만 새로 한다
    LaunchedEffect(com.gemi.viewer.data.Sync.revision) {
        val l = all
        if (com.gemi.viewer.data.Sync.revision > 0 && l != null) withContext(Dispatchers.IO) { progressFor(l) to Db.history(12) }.let { (p, h) -> progress = p; recent = h }
    }

    val view = if (shelf) Prefs.shelfView else Prefs.filesView
    fun setView(v: Int) { if (shelf) Prefs.shelfView = v else Prefs.filesView = v }
    val byAuthor = shelf && Prefs.shelfByAuthor
    val filter = if (shelf) app.readFilter else 0
    val items = remember(all, query, Prefs.sort, Prefs.sortDesc, Prefs.showHidden, Prefs.foldersFirst, view, byAuthor, app.authors, filter, if (filter > 0) progress else null) {
        val l = byState(arrange(all.orEmpty(), if (byAuthor) app.authors else null), filter, progress)
            .filter { !shelf || it.isDir || it.kind.readable }
            .filter { view != -1 || it.isDir || Kind.mayAnimate(it.name) }
        query?.takeIf { it.isNotBlank() }?.let { q -> l.filter { it.name.contains(q.trim(), true) } } ?: l
    }
    val grid = rememberLazyGridState()
    val order = Triple(Prefs.sort, Prefs.sortDesc, byAuthor)
    var shown by remember { mutableStateOf(order) }
    LaunchedEffect(all, order, app.revision) {
        val l = all
        if (byAuthor && l != null) { val a = withContext(Dispatchers.IO) { authorsOf(l) }; app.authors = app.authors - l.mapTo(HashSet()) { it.uri } + a }
        // 순서를 바꾸면 맨 위부터 보여준다
        if (shown != order) { shown = order; grid.requestScrollToItem(0) }
    }

    fun open(i: Item) {
        if (picked.isNotEmpty()) { if (picked.remove(i.uri) == null) picked[i.uri] = i; return }
        when {
            i.isDir && shelf -> app.go(Screen.Shelf(i.uri))
            i.isDir -> app.go(Screen.Files(i.uri))
            i.kind.readable -> app.read(i)
            else -> app.toast("열 수 없는 형식입니다")
        }
    }
    BackHandler(picked.isNotEmpty() || query != null) { if (picked.isNotEmpty()) picked.clear() else query = null }

    Scaffold(
        topBar = {
            if (picked.isNotEmpty()) SelectionBar(app, picked, items, uri) { dialog = it }
            else TopAppBar(
                navigationIcon = { if (app.canGoBack) IconButton({ app.goBack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로") } },
                title = {
                    if (query != null) SearchField(query!!, "이 폴더에서 검색", Modifier.fillMaxWidth()) { query = it }
                    else Text(uri?.let { Vfs.display(it).substringAfterLast('/') } ?: "책장", maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                actions = {
                    IconButton({ query = if (query == null) "" else null }) { Icon(if (query == null) Icons.Rounded.Search else Icons.Rounded.Close, "검색") }
                    var open by remember { mutableStateOf(false) }
                    Box {
                        IconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, "더 보기") }
                        DropdownMenu(open, { open = false }) {
                            @Composable fun entry(t: String, i: ImageVector, f: () -> Unit) = DropdownMenuItem({ Text(t) }, { open = false; f() }, leadingIcon = { Icon(i, null) })
                            if (uri != null) {
                                entry("새 폴더", Icons.Rounded.CreateNewFolder) { dialog = Dialog.NewFolder(uri) }
                                entry("이 폴더를 이미지 책으로 열기", Icons.AutoMirrored.Rounded.MenuBook) { app.read(Item(uri, Paths.name(uri), true)) }
                                if (!shelf) entry("책장에 추가", Icons.Rounded.LibraryAdd) { Db.addShelf(uri); app.toast("책장에 추가했습니다") }
                                if (!shelf && Paths.isNetwork(uri) && (uri.startsWith("dav:") || uri.count { it == '/' } > 2)) entry("읽던 위치 동기화 폴더로 쓰기", Icons.Rounded.Sync) { app.syncWith(uri) }
                                if (shelf) entry("탐색기에서 열기", Icons.Rounded.Folder) { app.go(Screen.Files(uri)) }
                            }
                            if (!shelf) volumes(ctx).filter { it != uri && !Paths.isNetwork(uri!!) }.forEach { v -> entry(if (v == INTERNAL) "내장 저장소" else "SD 카드 (${Paths.name(v)})", Icons.Rounded.SdCard) { app.reset(Screen.Files(v)) } }
                            if (shelf) entry("책장 폴더 관리", Icons.Rounded.LibraryBooks) { dialog = Dialog.ShelfFolders }
                            if (uri != null) entry("모두 선택", Icons.Rounded.SelectAll) { items.forEach { picked[it.uri] = it } }
                            entry("새로고침", Icons.Rounded.Refresh) { pulled = true; reload++ }
                        }
                    }
                })
        },
        bottomBar = { if (uri != null) PasteBar(app, uri) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (uri != null) Crumbs(uri, shelf) { u -> app.replace(if (shelf) Screen.Shelf(u) else Screen.Files(u!!)) }
            SortBar(view, items.size, shelf, if (shelf) app else null, ::setView)
            PullToRefreshBox(loading && pulled, { pulled = true; reload++ }, Modifier.fillMaxSize()) {
                when {
                    uri != null && !Paths.isNetwork(uri) && !storageAllowed(ctx) -> Empty(Icons.Rounded.Lock, "파일 접근 권한이 필요합니다", "권한 허용하기") { app.askPermission() }
                    error != null -> Empty(Icons.Rounded.CloudOff, error!!, "다시 시도") { reload++ }
                    all == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                    items.isEmpty() && uri == null && query == null && filter == 0 -> Empty(Icons.Rounded.LibraryBooks, "책장이 비어 있습니다\n탐색기에서 폴더를 열고 ⋮ 메뉴의 '책장에 추가'를 누르세요", "탐색기 열기") { app.reset(Screen.Files(INTERNAL)) }
                    items.isEmpty() -> Empty(Icons.Rounded.FolderOpen, if (query != null) "검색 결과가 없습니다" else if (filter > 0) "'${FILTERS[filter]}' 책이 없습니다" else "비어 있습니다")
                    else -> ItemGrid(items, view, shelf && Prefs.woodShelf && view > 0, grid, picked.keys, progress, ::open,
                        { i -> if (uri != null) picked[i.uri] = i else dialog = Dialog.ShelfFolders },
                        if (uri == null && query == null && recent.isNotEmpty()) ({ Recent(recent) { app.read(it) } }) else null)
                }
            }
        }
    }
    dialog?.let { Dialogs(app, it, { picked.clear() }) { dialog = null } }
}

@Composable
fun SearchField(v: String, hint: String, mod: Modifier, f: (String) -> Unit) = TextField(v, f, mod, placeholder = { Text(hint) }, singleLine = true, shape = CircleShape,
    textStyle = MaterialTheme.typography.bodyLarge,
    colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh))

/** 지금 위치. 누르면 그 폴더로 바로 올라간다. */
@Composable
private fun Crumbs(uri: String, shelf: Boolean, go: (String?) -> Unit) {
    val list = remember(uri) {
        val base = (if (shelf) Db.shelf().filter { Paths.isInside(uri, it) }.maxByOrNull { it.length } else null) ?: volumeOf(uri)
        buildList<Pair<String, String?>> {
            if (shelf) add("책장" to null)
            add(Vfs.display(base).substringAfterLast('/').ifEmpty { "/" } to base)
            var u = base
            uri.removePrefix(base).split('/').filter { it.isNotEmpty() }.forEach { u = Paths.child(u, it); add(it to u) }
        }
    }
    val state = rememberLazyListState()
    LaunchedEffect(uri) { state.scrollToItem(list.lastIndex) }
    if (list.size > 1) LazyRow(Modifier.fillMaxWidth(), state, contentPadding = PaddingValues(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        itemsIndexed(list) { n, (name, u) ->
            val last = n == list.lastIndex
            Text(name, Modifier.clip(CircleShape).clickable(!last) { go(u) }.padding(6.dp, 4.dp), maxLines = 1, fontSize = 13.sp,
                fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal, color = if (last) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (!last) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(14.dp), MaterialTheme.colorScheme.outline)
        }
    }
}

val FILTERS = listOf("전체", "안 읽음", "읽는 중", "다 읽음")

@Composable
fun SortMenu(names: List<Pair<String, String>>, now: String, desc: Boolean, pick: (String) -> Unit, flip: () -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }, contentPadding = PaddingValues(12.dp, 0.dp)) {
        Text((names.firstOrNull { it.first == now } ?: names[0]).second, fontSize = 13.sp)
        Icon(if (desc) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward, if (desc) "내림차순" else "오름차순", Modifier.padding(start = 4.dp).size(15.dp))
    }
    DropdownMenu(open, { open = false }) {
        names.forEach { (k, t) -> DropdownMenuItem({ Text(t) }, { pick(k); open = false }, trailingIcon = { if (k == now) Icon(Icons.Rounded.Check, null) }) }
        HorizontalDivider()
        DropdownMenuItem({ Text(if (desc) "오름차순으로" else "내림차순으로") }, { flip(); open = false }, leadingIcon = { Icon(Icons.Rounded.SwapVert, null) })
    }
}

@Composable
fun SortBar(view: Int, count: Int, author: Boolean = false, filter: AppState? = null, setView: (Int) -> Unit) = Row(Modifier.fillMaxWidth().padding(16.dp, 4.dp, 8.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
    var viewing by remember { mutableStateOf(false) }
    val names = listOfNotNull("name" to "이름순", ("author" to "작가순").takeIf { author }, "date" to "날짜순", "size" to "크기순")
    val views = listOf(Triple(0, "목록", Icons.AutoMirrored.Rounded.ViewList), Triple(2, "큰 표지", Icons.Rounded.GridView), Triple(3, "보통 표지", Icons.Rounded.Apps), Triple(4, "작은 표지", Icons.Rounded.ViewComfy), Triple(-1, "움짤만 재생", Icons.Rounded.Gif))
    Text("${count}개", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
    if (filter != null) Box(Modifier.padding(start = 4.dp)) {
        var open by remember { mutableStateOf(false) }
        TextButton({ open = true }, contentPadding = PaddingValues(12.dp, 0.dp)) { Text(FILTERS[filter.readFilter], fontSize = 13.sp); Icon(Icons.Rounded.FilterList, "거르기", Modifier.padding(start = 4.dp).size(15.dp)) }
        DropdownMenu(open, { open = false }) { FILTERS.forEachIndexed { i, t -> DropdownMenuItem({ Text(t) }, { filter.readFilter = i; open = false }, trailingIcon = { if (i == filter.readFilter) Icon(Icons.Rounded.Check, null) }) } }
    }
    Spacer(Modifier.weight(1f))
    SortMenu(names, if (author && Prefs.shelfByAuthor) "author" else Prefs.sort, Prefs.sortDesc, { k -> if (author) Prefs.shelfByAuthor = k == "author"; if (k != "author") Prefs.sort = k }) { Prefs.sortDesc = !Prefs.sortDesc }
    Box {
        IconButton({ viewing = true }) { Icon((views.firstOrNull { it.first == view } ?: views[2]).third, "보기 방식", tint = MaterialTheme.colorScheme.primary) }
        DropdownMenu(viewing, { viewing = false }) {
            views.forEach { (v, t, i) -> DropdownMenuItem({ Text(t) }, { setView(v); viewing = false }, leadingIcon = { Icon(i, null) }, trailingIcon = { if (v == view) Icon(Icons.Rounded.Check, null) }) }
        }
    }
}

@Composable
private fun Recent(list: List<Progress>, open: (Item) -> Unit) = Column(Modifier.padding(bottom = 8.dp)) {
    Text("이어서 보기", Modifier.padding(8.dp, 4.dp, 8.dp, 8.dp), style = MaterialTheme.typography.titleMedium)
    LazyRow(contentPadding = PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(list, key = { it.item.uri }) { p ->
            Column(Modifier.width(104.dp).clip(RoundedCornerShape(12.dp)).clickable { open(p.item) }) {
                Box(Modifier.fillMaxWidth().aspectRatio(.72f).clip(RoundedCornerShape(12.dp))) {
                    Thumb(p.item, false, Modifier.fillMaxSize())
                    ReadBar(p, Modifier.align(Alignment.BottomCenter))
                }
                Text(label(p.item), Modifier.padding(4.dp, 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
            }
        }
    }
    Text("내 책장", Modifier.padding(8.dp, 16.dp, 8.dp, 4.dp), style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun ReadBar(p: Progress, mod: Modifier) = Box(mod.fillMaxWidth().height(4.dp).background(Color(0x66000000))) {
    Box(Modifier.fillMaxHeight().fillMaxWidth(((p.page + 1f) / p.pages.coerceAtLeast(1)).coerceIn(0f, 1f)).background(Color(0xFFFF8FB3)))
}

@Composable
fun ItemGrid(items: List<Item>, view: Int, wood: Boolean, state: LazyGridState, picked: Set<String>, progress: Map<String, Progress>, open: (Item) -> Unit, long: (Item) -> Unit, header: (@Composable () -> Unit)? = null) = BoxWithConstraints {
    val cols = when (view) { 0 -> 1; -1 -> (maxWidth / 170.dp).toInt().coerceAtLeast(2); else -> (maxWidth / (360 / view).dp).toInt().coerceAtLeast(view) }
    // 빈 자리도 책장으로 채운다
    val rows = if (wood) (maxHeight / (maxWidth / cols * 1.3f + 40.dp)).toInt() + 1 else 0
    val filler = if (wood) maxOf(cols * rows - items.size, (cols - items.size % cols) % cols) else 0
    LazyVerticalGrid(GridCells.Fixed(cols), Modifier.fillMaxSize(), state, contentPadding = if (wood) PaddingValues(0.dp) else PaddingValues(8.dp, 0.dp, 8.dp, 24.dp)) {
        if (header != null) item(key = "header", span = { GridItemSpan(maxLineSpan) }) { header() }
        items(items, key = { it.uri }, contentType = { view }) { i ->
            val on = i.uri in picked
            val mod = Modifier.combinedClickable(onLongClick = { long(i) }) { open(i) }
            if (view == 0) Line(i, progress[i.uri], on, mod) else Cell(i, progress[i.uri], view == -1, wood, on, mod)
        }
        items(filler) { Column(Modifier.woodBoard()) { Box(Modifier.padding(8.dp, 8.dp, 8.dp, 0.dp).fillMaxWidth().aspectRatio(.72f)); Spacer(Modifier.height(40.dp)) } }
    }
}

@Composable
private fun Line(i: Item, p: Progress?, on: Boolean, mod: Modifier) {
    val date = if (i.time > 0) DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(i.time)) else ""
    BookRow(i, label(i), listOf(if (i.isDir) "" else size(i.size), date, p?.let { "${it.page + 1}/${it.pages}" } ?: "").filter { it.isNotEmpty() }.joinToString("  ·  "), p, mod, on)
}

/** 목록 한 줄. 히스토리, 북마크, 작가에서도 같은 모양을 쓴다. */
@Composable
fun BookRow(i: Item, title: String, sub: String, p: Progress?, mod: Modifier, on: Boolean = false, trailing: @Composable () -> Unit = {}) = Row(
    Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).then(mod).fillMaxWidth().padding(8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.size(48.dp, 64.dp).clip(RoundedCornerShape(10.dp))) {
        Thumb(i, false, Modifier.fillMaxSize())
        if (p != null) ReadBar(p, Modifier.align(Alignment.BottomCenter))
        if (on) Checked()
    }
    Column(Modifier.padding(start = 14.dp).weight(1f)) {
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
        if (sub.isNotEmpty()) Text(sub, Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    trailing()
}

@Composable
private fun Checked() = Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = .45f)), Alignment.Center) { Icon(Icons.Rounded.CheckCircle, "선택됨", tint = Color.White) }

private fun Modifier.woodBoard() = drawBehind {
    val board = 40.dp.toPx()
    drawRect(Brush.verticalGradient(listOf(Color(0xFFC49C74), Color(0xFFE6CBA6), Color(0xFFDFC199)), endY = size.height - board))
    drawRect(Color(0xFFD5AE80), Offset(0f, size.height - board), Size(size.width, board))
    drawRect(Color(0xFF9A7049), Offset(0f, size.height - 3.dp.toPx()), Size(size.width, 3.dp.toPx()))
}

private fun label(i: Item) = if (Prefs.showExt || i.isDir) i.name else i.name.substringBeforeLast('.')

@Composable
private fun Tag(t: String, mod: Modifier, color: Color = Color(0xB31A1216)) = Text(t, mod.padding(6.dp).background(color, CircleShape).padding(7.dp, 2.dp), Color.White, 10.sp, fontWeight = FontWeight.SemiBold, lineHeight = 13.sp)

@Composable
private fun Cell(i: Item, p: Progress?, play: Boolean, wood: Boolean, on: Boolean, mod: Modifier) {
    val round = RoundedCornerShape(if (wood) 4.dp else 12.dp)
    val stack = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(if (wood) Modifier.woodBoard().then(mod) else Modifier.padding(horizontal = 1.dp).clip(RoundedCornerShape(14.dp)).then(mod)) {
        Box(
            Modifier.padding(6.dp, 8.dp, 6.dp, 0.dp)
                // 폴더는 책이 겹쳐 있는 모양으로 구분한다
                .drawBehind { if (i.isDir && !wood) { val r = CornerRadius(12.dp.toPx()); drawRoundRect(stack, Offset(8.dp.toPx(), -5.dp.toPx()), Size(size.width - 16.dp.toPx(), 30.dp.toPx()), r) } }
                .fillMaxWidth().aspectRatio(if (play) 1f else .72f).shadow(if (wood) 4.dp else 2.dp, round).clip(round)
        ) {
            Thumb(i, play, Modifier.fillMaxSize())
            if (!i.isDir && Prefs.newDays > 0 && p == null && System.currentTimeMillis() - i.time < Prefs.newDays * 86400000L) Tag("NEW", Modifier.align(Alignment.TopStart), Color(0xFFE0648C))
            if ((i.ext == "gif" || i.ext == "apng") && !play) Tag(i.ext.uppercase(), Modifier.align(Alignment.TopEnd))
            if (Prefs.showCount && p != null) Tag("${p.page + 1}/${p.pages}", Modifier.align(Alignment.BottomEnd).padding(bottom = 2.dp))
            if (p != null) ReadBar(p, Modifier.align(Alignment.BottomCenter))
            if (on) Checked()
        }
        Text(label(i), Modifier.fillMaxWidth().height(40.dp).padding(8.dp, 5.dp, 8.dp, 0.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, lineHeight = 15.sp,
            textAlign = if (wood) TextAlign.Center else TextAlign.Start, color = if (wood) Color(0xFF3B2412) else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun Thumb(i: Item, play: Boolean, mod: Modifier) {
    val icon = when (i.kind) { Kind.DIR -> Icons.Rounded.Folder; Kind.IMAGE -> Icons.Rounded.Image; Kind.ARCHIVE -> Icons.AutoMirrored.Rounded.MenuBook; Kind.PDF -> Icons.Rounded.PictureAsPdf; Kind.TEXT -> Icons.AutoMirrored.Rounded.Article; else -> Icons.AutoMirrored.Rounded.InsertDriveFile }
    val c = MaterialTheme.colorScheme
    val net = Paths.isNetwork(i.uri)
    // 서버의 공유 폴더 자체는 뒤져보지 않는다
    val skip = i.kind == Kind.OTHER || i.kind == Kind.TEXT || (net && (!Prefs.netCovers || (i.uri.startsWith("smb:") && i.uri.count { it == '/' } < 4)))
    var shown by remember(i.uri, i.time) { mutableStateOf(false) }
    Box(mod.background(if (shown || i.isDir) c.surfaceContainerHigh else c.surfaceContainerHighest), Alignment.Center) {
        if (!shown) Icon(icon, null, Modifier.fillMaxSize(.42f), tint = if (i.isDir) c.primary else c.onSurfaceVariant.copy(alpha = .6f))
        if (!skip) AsyncImage(remember(i, play) { if (play && !i.isDir) Moving(i) else Cover(i) }, null, Images.loader, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onSuccess = { shown = true })
        if (i.isDir && shown) Icon(Icons.Rounded.Folder, null, Modifier.align(Alignment.BottomStart).padding(5.dp).background(Color(0xB31A1216), CircleShape).padding(4.dp).size(13.dp), tint = Color.White)
    }
}

@Composable
fun Empty(icon: ImageVector, text: String, action: String? = null, f: () -> Unit = {}) =
    // 당겨서 새로고침이 되도록 스크롤 가능한 영역으로 둔다
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp, 120.dp, 32.dp, 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(96.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), Alignment.Center) { Icon(icon, null, Modifier.size(42.dp), tint = MaterialTheme.colorScheme.primary) }
        Text(text, Modifier.padding(16.dp, 20.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 22.sp)
        if (action != null) Button(f) { Text(action) }
    }

@Composable
fun SelectionBar(app: AppState, picked: MutableMap<String, Item>, all: List<Item>, dir: String?, show: (Dialog) -> Unit) {
    val list = picked.values.toList()
    TopAppBar(
        navigationIcon = { IconButton({ picked.clear() }) { Icon(Icons.Rounded.Close, "선택 해제") } },
        title = { Text("${picked.size}개") },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        actions = {
            IconButton({ app.clip = Clip(list, true); picked.clear() }) { Icon(Icons.Rounded.ContentCut, "잘라내기") }
            IconButton({ app.clip = Clip(list, false); picked.clear() }) { Icon(Icons.Rounded.ContentCopy, "복사") }
            IconButton({ show(Dialog.Delete(list)) }) { Icon(Icons.Rounded.Delete, "삭제") }
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, "더 보기") }
                DropdownMenu(open, { open = false }) {
                    @Composable fun entry(t: String, f: () -> Unit) = DropdownMenuItem({ Text(t) }, { open = false; f() })
                    list.singleOrNull()?.let { one ->
                        entry("이름 변경") { show(Dialog.Rename(one)) }
                        entry("작가 지정") { show(Dialog.SetAuthor(one)) }
                        if (one.isDir) entry("이미지 책으로 열기") { picked.clear(); app.read(one) }
                    }
                    if (list.any { it.isDir }) entry("책장에 추가") { list.filter { it.isDir }.forEach { Db.addShelf(it.uri) }; picked.clear(); app.toast("책장에 추가했습니다") }
                    if (dir != null && list.any { Paths.isNetwork(it.uri) }) entry("폰에 다운로드") { app.download(list); picked.clear() }
                    entry("모두 선택") { all.forEach { picked[it.uri] = it } }
                }
            }
        })
}

@Composable
fun PasteBar(app: AppState, dir: String) {
    val c = app.clip ?: return
    if (app.job != null) return
    Surface(Modifier.padding(12.dp, 8.dp), RoundedCornerShape(24.dp), MaterialTheme.colorScheme.primaryContainer, shadowElevation = 4.dp) {
        Row(Modifier.fillMaxWidth().padding(20.dp, 6.dp, 8.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${c.items.size}개 ${if (c.move) "이동" else "복사"}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            TextButton({ app.clip = null }) { Text("취소") }
            Button({ app.paste(dir) }) { Text("여기에 붙여넣기") }
        }
    }
}

sealed interface Dialog {
    data class NewFolder(val dir: String) : Dialog
    data class Rename(val item: Item) : Dialog
    data class SetAuthor(val item: Item) : Dialog
    data class Delete(val items: List<Item>) : Dialog
    data object ShelfFolders : Dialog
}

@Composable
fun Dialogs(app: AppState, d: Dialog, done: () -> Unit, close: () -> Unit) {
    when (d) {
        is Dialog.NewFolder -> Ask("새 폴더", "", close) { app.mkdir(d.dir, it.trim()) }
        is Dialog.Rename -> Ask("이름 변경", d.item.name, close) { if (it.trim() != d.item.name) app.rename(d.item, it.trim()); done() }
        is Dialog.SetAuthor -> Ask("작가 지정 (비우면 자동)", Authors.parse(d.item.name)?.names?.joinToString(", ").orEmpty(), close, true) { app.io { Db.setAuthor(d.item.uri, it) }; done() }
        is Dialog.Delete -> AlertDialog(close, title = { Text("${d.items.size}개를 삭제할까요?") },
            text = { Text(d.items.take(5).joinToString("\n") { it.name } + (if (d.items.size > 5) "\n…" else "") + "\n\n휴지통 없이 바로 지워집니다." + if (d.items.any { it.isDir }) " 폴더 안의 파일도 모두 지워집니다." else "") },
            confirmButton = { TextButton({ app.delete(d.items); done(); close() }) { Text("삭제", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(close) { Text("취소") } })
        Dialog.ShelfFolders -> {
            var list by remember { mutableStateOf(Db.shelf()) }
            AlertDialog(close, title = { Text("책장 폴더") }, text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (list.isEmpty()) Text("탐색기에서 폴더를 연 뒤 ⋮ 메뉴의 '책장에 추가'를 누르세요.")
                    list.forEach { u ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(Vfs.display(u), Modifier.weight(1f), fontSize = 14.sp)
                            IconButton({ Db.removeShelf(u); list = Db.shelf(); app.revision++ }) { Icon(Icons.Rounded.RemoveCircleOutline, "책장에서 빼기") }
                        }
                    }
                }
            }, confirmButton = { TextButton(close) { Text("닫기") } }, dismissButton = { TextButton({ close(); app.reset(Screen.Files(INTERNAL)) }) { Text("탐색기 열기") } })
        }
    }
}

@Composable
fun Ask(title: String, initial: String, close: () -> Unit, allowEmpty: Boolean = false, ok: (String) -> Unit) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(close, title = { Text(title) }, text = { OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth()) },
        confirmButton = { TextButton({ ok(t); close() }, enabled = allowEmpty || t.isNotBlank()) { Text("확인") } },
        dismissButton = { TextButton(close) { Text("취소") } })
}
