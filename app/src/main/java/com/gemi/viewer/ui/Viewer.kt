@file:OptIn(ExperimentalMaterial3Api::class)
package com.gemi.viewer.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.magnifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.gemi.viewer.book.*
import com.gemi.viewer.data.Act
import com.gemi.viewer.data.Db
import com.gemi.viewer.data.Keys
import com.gemi.viewer.data.Touch
import com.gemi.viewer.data.Prefs
import com.gemi.viewer.storage.Item
import com.gemi.viewer.storage.Kind
import com.gemi.viewer.storage.Paths
import com.gemi.viewer.storage.Vfs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** 화면 한 장에 들어가는 페이지들. 양면이면 두 장. */
fun spreads(count: Int, double: Boolean, coverAlone: Boolean): List<List<Int>> {
    if (!double) return List(count) { listOf(it) }
    val out = ArrayList<List<Int>>()
    var i = 0
    if (coverAlone && count > 0) out += listOf(i++)
    while (i < count) { out += if (i + 1 < count) listOf(i, i + 1) else listOf(i); i += 2 }
    return out
}

@Composable
fun ViewerScreen(app: AppState, s: Screen.Viewer) {
    val ctx = LocalContext.current
    var open by remember(s.item.uri) { mutableStateOf<OpenBook?>(null) }
    var error by remember(s.item.uri) { mutableStateOf<String?>(null) }
    var start by remember(s.item.uri) { mutableIntStateOf(0) }
    var since by remember(s.item.uri) { mutableLongStateOf(Long.MAX_VALUE) }
    val lookUri = if (s.item.kind == Kind.IMAGE) Paths.parent(s.item.uri)!! else s.item.uri

    LaunchedEffect(s.item.uri) {
        var opened: OpenBook? = null
        try {
            // 글자로 된 책은 텍스트 화면에서 본다
            if (s.item.ext == "epub" && withContext(Dispatchers.IO) { com.gemi.viewer.book.Epub.lines(s.item) } != null) { if (app.screen == s) app.replace(Screen.Text(s.item, s.page)); return@LaunchedEffect }
            val b = withContext(Dispatchers.IO) { OpenBook(ctx.applicationContext, s.item, Books.open(ctx, s.item)).also { opened = it } }
            if (b.book.pages.isEmpty()) { b.close(); error = "볼 수 있는 이미지가 없습니다" }
            else {
                val (p, look) = withContext(Dispatchers.IO) { Db.progressOf(s.item) to Db.look(lookUri) }
                val saved = p?.page
                if (s.page == null && !Prefs.alwaysFirst && s.item.kind != Kind.IMAGE) since = p?.opened ?: 0
                Prefs.look = Prefs.Look(lookUri, com.gemi.viewer.data.Saved.parse(look))
                start = (s.page ?: if (s.item.kind == Kind.IMAGE) b.book.pages.indexOf(s.item.name) else if (Prefs.alwaysFirst) 0 else saved ?: 0).coerceIn(b.book.pages.indices)
                open = b
            }
            opened = null
        } catch (e: CancellationException) { throw e } catch (e: Throwable) { error = failed("책 열기", e, s.item) }
        finally { opened?.close() }
    }
    DisposableEffect(lookUri) { onDispose { if (Prefs.look?.uri == lookUri) Prefs.look = null } }
    DisposableEffect(open) { val b = open; onDispose { b?.let { Thread { it.close() }.start() } } }
    ViewerWindow()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val b = open
        when {
            error != null -> Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(error!!, color = Color.White); TextButton({ app.back() }) { Text("돌아가기") }
            }
            b == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            else -> key(b) { Reader(app, b, start, since) }
        }
    }
}

/** 전체 화면, 화면 켜짐, 방향, 밝기 */
@Composable
fun ViewerWindow() {
    val view = LocalView.current
    val act = LocalContext.current as Activity
    DisposableEffect(Unit) {
        val c = WindowCompat.getInsetsController(act.window, view)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            c.show(WindowInsetsCompat.Type.systemBars())
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            act.window.attributes = act.window.attributes.apply { screenBrightness = -1f }
        }
    }
    LaunchedEffect(Prefs.keepOn, Prefs.orientation, Prefs.brightness) {
        if (Prefs.keepOn) act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        act.requestedOrientation = when (Prefs.orientation) { "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT; "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        act.window.attributes = act.window.attributes.apply { screenBrightness = if (Prefs.brightness < 0) -1f else (Prefs.brightness / 100f).coerceIn(.01f, 1f) }
    }
}

@Composable
private fun Reader(app: AppState, b: OpenBook, start: Int, since: Long) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val count = b.book.pages.size
    var page by remember { mutableIntStateOf(start) }
    var bars by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var slideshow by remember { mutableStateOf(false) }
    var jump by remember { mutableStateOf<Int?>(null) }
    val ctl = remember { Ctl() }
    /** 멀리 뛰기 전에 보던 쪽 */
    var origin by remember { mutableStateOf<Int?>(null) }
    var lens by remember { mutableStateOf<Offset?>(null) }
    var zones by remember { mutableStateOf(!Prefs.zonesSeen && Prefs.tapZones) }
    val web = Prefs.mode == "webtoon"
    val mirrored = Prefs.rtl && Prefs.mirrorZones && !web
    var changing by remember { mutableStateOf(false) }

    fun neighbour(step: Int) {
        if (changing) return
        changing = true
        scope.launch {
            val next = runCatching {
                withContext(Dispatchers.IO) {
                    val dir = Paths.parent(b.item.uri) ?: return@withContext null
                    val all = Vfs.of(dir).list(dir)
                    // 책장에서 열었으면 책장에 보이던 순서를 따른다
                    val list = arrange(all, if (Prefs.shelfByAuthor && app.stack.getOrNull(app.stack.lastIndex - 1) is Screen.Shelf) authorsOf(all) else null).filter { if (b.item.isDir) it.isDir else it.kind == Kind.ARCHIVE || it.kind == Kind.PDF }
                    val at = list.indexOfFirst { it.uri == b.item.uri }
                    if (at < 0) null else list.getOrNull(at + step)
                }
            }.getOrNull()
            if (next != null) { app.toast(next.name); app.replace(Screen.Viewer(next, if (step < 0 && Prefs.prevAtEnd) Int.MAX_VALUE else null)) }
            else { app.toast(if (step > 0) "마지막입니다" else "처음입니다"); slideshow = false }
            changing = false
        }
    }
    fun step(d: Int) {
        if (ctl.turn(d)) return
        if (Prefs.autoNext && b.item.kind != Kind.IMAGE) neighbour(d) else { app.toast(if (d > 0) "마지막 페이지입니다" else "첫 페이지입니다"); slideshow = false }
    }

    fun jumpTo(p: Int) { val t = p.coerceIn(0, count - 1); if (t != page) { origin = page; jump = t } }
    fun leap(n: Int) { val d = if (n > 0) 1 else -1; if (ctl.can(d)) jumpTo(page + n) else step(d) }
    fun run(a: Act, at: Offset? = null) {
        when (a) {
            Act.NONE -> {}
            Act.MENU -> bars = !bars
            Act.CLOSE -> if (bars) bars = false else app.back()
            Act.NEXT -> step(1); Act.PREV -> step(-1)
            Act.DOWN -> if (!ctl.scroll(1)) step(1); Act.UP -> if (!ctl.scroll(-1)) step(-1)
            Act.FWD5 -> leap(5); Act.BACK5 -> leap(-5); Act.FWD10 -> leap(10); Act.BACK10 -> leap(-10)
            Act.FIRST -> jumpTo(0); Act.LAST -> jumpTo(count - 1)
            Act.NEXT_BOOK -> neighbour(1); Act.PREV_BOOK -> neighbour(-1)
            Act.RETURN -> origin?.let { jumpTo(it) } ?: app.toast("돌아갈 쪽이 없습니다")
            Act.GOTO -> sheet = "goto"; Act.GRID -> sheet = "grid"; Act.OPTIONS -> sheet = "options"; Act.DELETE -> sheet = "delete"
            Act.ZOOM -> ctl.zoom(null, at); Act.ZOOM_IN -> ctl.zoom(1.25f, at); Act.ZOOM_OUT -> ctl.zoom(.8f, at)
            Act.LENS -> lens = at
            Act.RTL -> { Prefs.rtl = !Prefs.rtl; app.toast(if (Prefs.rtl) "오른쪽 → 왼쪽" else "왼쪽 → 오른쪽") }
            Act.MODE -> { Prefs.mode = if (Prefs.mode == "page") "webtoon" else "page"; app.toast(if (Prefs.mode == "page") "페이지 보기" else "웹툰 보기") }
            Act.SPREAD -> { Prefs.spread = if (Prefs.spread == "on") "off" else "on"; app.toast(if (Prefs.spread == "on") "두 쪽 보기" else "한 쪽 보기") }
            Act.FIT -> { Prefs.fit = if (Prefs.fit == "screen") "width" else "screen"; app.toast(if (Prefs.fit == "screen") "화면에 맞춤" else "너비에 맞춤") }
            Act.ROTATE -> Prefs.orientation = if (Prefs.orientation == "landscape") "portrait" else "landscape"
            Act.TURN -> Prefs.turn = (Prefs.turn + 1) % 4
            Act.FLIP -> { Prefs.flip = !Prefs.flip; app.toast(if (Prefs.flip) "좌우 반전" else "좌우 반전 끔") }
            Act.CROP -> { Prefs.crop = !Prefs.crop; app.toast("여백 자르기 " + if (Prefs.crop) "켬" else "끔") }
            Act.GRAY -> Prefs.filter = if (Prefs.filter == "gray") "none" else "gray"
            Act.BRIGHTER -> { dim(5); app.toast("밝기 ${Prefs.brightness}%") }; Act.DARKER -> { dim(-5); app.toast("밝기 ${Prefs.brightness}%") }
            Act.BOOKMARK -> app.io("북마크에 추가했습니다") { Db.addBookmark(b.item, page) }
            Act.SLIDESHOW -> { bars = false; slideshow = !slideshow }
            Act.SHARE -> scope.launch {
                try { ctx.startActivity(withContext(Dispatchers.IO) { sharePage(ctx.applicationContext, b, page) }) }
                catch (e: CancellationException) { throw e } catch (e: Exception) { app.toast(failed("공유", e, b.item)) }
            }
            Act.ZONES -> zones = !zones
        }
    }
    fun openControls() { app.replace(Screen.Viewer(b.item, page)); app.go(Screen.Controls) }
    SideEffect { app.padPass = bars }

    LaunchedEffect(page) {
        if (b.item.kind != Kind.IMAGE) withContext(Dispatchers.IO) { Db.saveProgress(b.item, page, count) }
        // 다음 두 장과 이전 한 장을 미리 준비
        for (i in listOf(page + 1, page + 2, page - 1)) if (i in 0 until count) {
            val animated = withContext(Dispatchers.IO) { runCatching { b.info(i) }.getOrNull()?.animated } ?: continue
            if (!animated && Prefs.mode == "page") Images.loader.enqueue(request(ctx, b, i))
        }
    }
    // 책을 펼친 뒤에 다른 기기의 위치가 도착하면 옮길지 묻는다
    var other by remember { mutableStateOf<com.gemi.viewer.data.Mark?>(null) }
    var known by remember { mutableLongStateOf(since) }
    LaunchedEffect(com.gemi.viewer.data.Sync.revision) {
        if (com.gemi.viewer.data.Sync.revision == 0 || known == Long.MAX_VALUE) return@LaunchedEffect
        val m = withContext(Dispatchers.IO) { Db.mark(b.item) } ?: return@LaunchedEffect
        if (m.opened > known) { known = m.opened; if (m.page != page) other = m }
    }
    other?.let { m -> AlertDialog({ other = null }, title = { Text("다른 기기에서 이어 읽기") }, text = { Text("다른 기기에서 ${m.page + 1}쪽까지 봤습니다. 그 쪽으로 이동할까요?") },
        confirmButton = { TextButton({ jumpTo(m.page); other = null }) { Text("이동") } }, dismissButton = { TextButton({ other = null }) { Text("그대로") } }) }
    LaunchedEffect(slideshow) { while (slideshow) { delay(Prefs.slideSeconds * 1000L); step(1) } }
    DisposableEffect(Unit) {
        var last = 0L
        app.keyHandler = handler@{ k, repeat ->
            val a = keyAct(k) ?: return@handler false
            if (bars && k in MENU_KEYS) return@handler false
            val now = android.os.SystemClock.uptimeMillis()
            // 누르고 있을 때 너무 빨리 넘어가지 않게
            if (repeat && (!a.repeat || now - last < 220)) return@handler true
            last = now; if (zones) { zones = false; Prefs.zonesSeen = true } else run(a)
            true
        }
        onDispose { app.keyHandler = null }
    }
    // 오른쪽 스틱으로 부드럽게 움직이기
    LaunchedEffect(Unit) {
        while (true) {
            snapshotFlow { app.stick }.first { it != Offset.Zero }
            var t = withFrameNanos { it }
            while (app.stick != Offset.Zero) withFrameNanos { n -> val s = (n - t) / 1e9f; t = n; ctl.pan(app.stick * (s * 2600f * app.stick.getDistance())) }
        }
    }
    BackHandler(bars || slideshow || zones) { bars = false; slideshow = false; if (zones) { zones = false; Prefs.zonesSeen = true } }

    val bg = when (Prefs.background) { "white" -> Color.White; "gray" -> Color(0xFF303030); else -> Color.Black }
    BoxWithConstraints(Modifier.fillMaxSize().background(bg)) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val double = remember(web, Prefs.touchMap, Prefs.layoutPage, Prefs.layoutWeb, Prefs.doubleTapZoom) { Touch.acts(web, Touch.DOUBLE).any { it != Act.NONE } }
        fun touch(gesture: Int, o: Offset) {
            if (bars || slideshow) { if (gesture == Touch.TAP) { bars = false; slideshow = false }; return }
            val x = o.x / w
            val a = if (Prefs.tapZones) Touch.act(web, gesture, Touch.hit(Touch.layout(web), if (mirrored) 1f - x else x, o.y / h)) else if (gesture == Touch.LONG) Act.LENS else if (gesture == Touch.TAP) Act.MENU else Act.NONE
            run(a, o)
        }
        Box(Modifier.fillMaxSize()
            // 돋보기를 띄운 손가락은 돋보기만 움직인다
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (lens != null) { e.changes.firstOrNull { it.pressed }?.let { lens = it.position }; e.changes.forEach { it.consume() } }
                    } while (e.changes.any { it.pressed })
                    lens = null
                }
            }
            .magnifier(sourceCenter = { lens ?: Offset.Unspecified }, magnifierCenter = { lens?.let { val up = 150.dp.toPx(); Offset(it.x, if (it.y > up * 1.5f) it.y - up else it.y + up) } ?: Offset.Unspecified },
                zoom = Prefs.lensZoom / 100f, size = DpSize(230.dp, 170.dp), cornerRadius = 24.dp)) {
            if (web) Webtoon(b, page, jump, { jump = null }, h, { page = it }, ctl, double, ::touch)
            else Paged(b, page, w, h, jump, { jump = null }, { page = it }, ctl, double, ::touch)
        }
        if (Prefs.blueLight > 0) Box(Modifier.fillMaxSize().background(Color(1f, .55f, 0f, Prefs.blueLight / 100f * .4f)))

        if (Prefs.edgeBrightness) EdgeBrightness(Modifier.align(Alignment.CenterStart)) { g, o -> touch(g, Offset(o.x, o.y + h * .15f)) }
        if (Prefs.showInfo && !bars) Text((if (Prefs.showClock) clock() + "  ·  " else "") + "${page + 1} / $count", Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).background(Color(0x80171215), CircleShape).padding(10.dp, 3.dp), Color(0xE6FFFFFF), 11.sp)

        if (zones) {
            val acts = Touch.acts(web, Touch.TAP)
            ZoneMap(Touch.layout(web), Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { zones = false; Prefs.zonesSeen = true } }, mirrored, Color(0x99FFB1C8), Color(0x99171215), { acts[it].label }, 15.sp, Color.White)
            Text("이렇게 나눠서 누릅니다. 아무 곳이나 누르면 닫힙니다.\n보기 설정 → 터치 · 키 설정에서 바꿀 수 있습니다.", Modifier.align(androidx.compose.ui.BiasAlignment(0f, .22f)).padding(24.dp).background(Color(0xF21F191C), RoundedCornerShape(16.dp)).padding(16.dp, 12.dp), Color.White, 13.sp, lineHeight = 20.sp)
        }
        AnimatedVisibility(bars, Modifier.align(Alignment.TopCenter), fadeIn() + slideInVertically { -it }, fadeOut() + slideOutVertically { -it }) {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xF21F191C)),
                navigationIcon = { IconButton({ app.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로") } },
                title = { Column { Text(b.item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp); Text(b.book.pages[page].substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                actions = {
                    IconButton({ run(Act.SHARE) }) { Icon(Icons.Rounded.Share, "현재 쪽 공유") }
                    IconButton({ run(Act.BOOKMARK) }) { Icon(Icons.Rounded.BookmarkAdd, "북마크 추가") }
                    IconButton({ run(Act.SLIDESHOW) }) { Icon(Icons.Rounded.Slideshow, "슬라이드쇼") }
                    IconButton({ sheet = "options" }) { Icon(Icons.Rounded.Tune, "보기 설정") }
                })
        }
        AnimatedVisibility(bars, Modifier.align(Alignment.BottomCenter), fadeIn() + slideInVertically { it }, fadeOut() + slideOutVertically { it }) {
            Surface(shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = Color(0xF21F191C)) {
                Column(Modifier.navigationBarsPadding().padding(16.dp, 12.dp, 16.dp, 8.dp)) {
                    var drag by remember { mutableStateOf<Float?>(null) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${(drag?.roundToInt() ?: page) + 1}", Modifier.clip(CircleShape).clickable { sheet = "goto" }.widthIn(min = 32.dp).padding(4.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                        // 오른쪽에서 왼쪽으로 읽을 때는 슬라이더 방향도 맞춘다
                        CompositionLocalProvider(LocalLayoutDirection provides if (Prefs.rtl && Prefs.mode == "page") LayoutDirection.Rtl else LayoutDirection.Ltr) {
                            Slider(drag ?: page.toFloat(), { drag = it }, Modifier.weight(1f).padding(horizontal = 8.dp), enabled = count > 1, valueRange = 0f..(count - 1).coerceAtLeast(1).toFloat(),
                                onValueChangeFinished = { drag?.let { jumpTo(it.roundToInt()) }; drag = null })
                        }
                        Text("$count", Modifier.clip(CircleShape).clickable { sheet = "goto" }.widthIn(min = 32.dp).padding(4.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(Modifier.fillMaxWidth()) {
                        @Composable fun tool(t: String, i: ImageVector, f: () -> Unit) = Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable(onClick = f).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(i, null, Modifier.size(24.dp)); Text(t, Modifier.padding(top = 3.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        tool("이전 책", Icons.Rounded.SkipPrevious) { neighbour(-1) }
                        tool("쪽 목록", Icons.Rounded.GridView) { sheet = "grid" }
                        tool(if (Prefs.rtl) "우 → 좌" else "좌 → 우", if (Prefs.rtl) Icons.Rounded.FormatTextdirectionRToL else Icons.Rounded.FormatTextdirectionLToR) { Prefs.rtl = !Prefs.rtl }
                        tool(if (Prefs.mode == "page") "페이지" else "웹툰", if (Prefs.mode == "page") Icons.Rounded.AutoStories else Icons.Rounded.ViewDay) { Prefs.mode = if (Prefs.mode == "page") "webtoon" else "page" }
                        tool("다음 책", Icons.Rounded.SkipNext) { neighbour(1) }
                    }
                }
            }
        }
    }
    when (sheet) {
        "options" -> ModalBottomSheet({ sheet = null }) { ViewerOptions(::openControls) }
        "goto" -> GoTo(page, count, { sheet = null }) { jumpTo(it); bars = false }
        "delete" -> AlertDialog({ sheet = null }, title = { Text("삭제할까요?") }, text = { Text("${b.item.name}\n되돌릴 수 없습니다.") },
            confirmButton = { TextButton({ sheet = null; app.delete(listOf(b.item)); app.back() }) { Text("삭제") } }, dismissButton = { TextButton({ sheet = null }) { Text("취소") } })
        "grid" -> ModalBottomSheet({ sheet = null }, sheetState = rememberModalBottomSheetState(true)) {
            LazyVerticalGrid(GridCells.Adaptive(88.dp), state = rememberLazyGridState((page - 4).coerceAtLeast(0)), contentPadding = PaddingValues(12.dp, 0.dp, 12.dp, 24.dp)) {
                items(count) { i ->
                    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { jumpTo(i); sheet = null; bars = false }.background(if (i == page) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        AsyncImage(ImageRequest.Builder(ctx).data(Page(b, i)).memoryCacheKey("t:${b.session}#$i").size(240, 340).build(), null, Images.loader, Modifier.fillMaxWidth().aspectRatio(.72f).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                        Text("${i + 1}", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

/** 지금 보이는 화면을 바깥에서 움직이는 손잡이 */
class Ctl {
    var can: (Int) -> Boolean = { false }
    /** 한 걸음 움직인다. 더 갈 곳이 없으면 false */
    var turn: (Int) -> Boolean = { false }
    /** 쪽 안에서 스크롤한다. 끝이면 false */
    var scroll: (Int) -> Boolean = { false }
    /** 배율을 곱한다. null 이면 확대와 원래 크기를 오간다 */
    var zoom: (Float?, Offset?) -> Unit = { _, _ -> }
    var pan: (Offset) -> Unit = {}
}

/** 메뉴가 열려 있을 때 메뉴 안을 움직이는 데 쓰는 버튼 */
val MENU_KEYS = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_TAB)

/** 이 버튼에 지정된 동작. 우리가 처리하지 않을 버튼이면 null */
fun keyAct(k: Int): Act? {
    if (!Prefs.volumeKeys && (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN)) return null
    return Keys.act(k, Prefs.rtl && Prefs.mirrorZones && Prefs.mode == "page")?.takeIf { it != Act.NONE }
}
fun dim(d: Int) { Prefs.brightness = ((if (Prefs.brightness < 0) 50 else Prefs.brightness) + d).coerceIn(0, 100) }

@Composable
private fun clock(): String {
    val c = LocalContext.current
    val now by produceState("") { while (true) {
        value = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date()) + "  ${c.getSystemService(android.os.BatteryManager::class.java).getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)}%"
        delay(20_000)
    } }
    return now
}

@Composable
private fun GoTo(page: Int, count: Int, close: () -> Unit, go: (Int) -> Unit) {
    var t by remember { mutableStateOf("") }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    fun ok() { t.toIntOrNull()?.let { go(it - 1); close() } }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(close, title = { Text("쪽 번호로 이동") }, text = {
        OutlinedTextField(t, { v -> t = v.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, label = { Text("1 ~ $count (지금 ${page + 1})") },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = androidx.compose.ui.text.input.ImeAction.Go), keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { ok() }))
    }, confirmButton = { TextButton(::ok, enabled = t.isNotEmpty()) { Text("이동") } }, dismissButton = { TextButton(close) { Text("취소") } })
}

private fun request(c: android.content.Context, b: OpenBook, i: Int) = ImageRequest.Builder(c).data(Page(b, i))
    .size(2160, 4096).scale(Scale.FIT).precision(Precision.INEXACT)
    .apply {
        val still = b.cached(i)?.animated == false
        val crop = Prefs.crop && still; val sharp = if (still) Prefs.sharp else 0
        memoryCacheKey("${b.session}#$i${if (crop) "c" else ""}${if (sharp > 0) "s$sharp" else ""}")
        if (crop || sharp > 0) transformations(listOfNotNull(CropBorders.takeIf { crop }, com.gemi.viewer.book.Sharpen(sharp).takeIf { sharp > 0 }))
    }.build()

@Composable
private fun Paged(b: OpenBook, page: Int, w: Int, h: Int, jump: Int?, jumped: () -> Unit, onPage: (Int) -> Unit, ctl: Ctl, double: Boolean, touch: (Int, Offset) -> Unit) {
    val pageNow by rememberUpdatedState(page)
    val two = Prefs.spread == "on" || (Prefs.spread == "auto" && w > h)
    val sheets = remember(two, Prefs.coverAlone) { spreads(b.book.pages.size, two, Prefs.coverAlone) }
    fun at(p: Int) = sheets.indexOfFirst { p in it }.coerceAtLeast(0)
    key(sheets) {
        val pager = rememberPagerState(at(page)) { sheets.size }
        val scope = rememberCoroutineScope()
        var zoomed by remember { mutableStateOf(false) }
        LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.distinctUntilChanged().collect { zoomed = false; if (pageNow !in sheets[it]) onPage(sheets[it].first()) } }
        LaunchedEffect(jump) { jump?.let { pager.scrollToPage(at(it)); jumped() } }
        SideEffect {
            ctl.can = { d -> pager.targetPage + d in sheets.indices }
            ctl.turn = { d ->
                val t = pager.targetPage + d
                if (t in sheets.indices) scope.launch { if (Prefs.animatePage) pager.animateScrollToPage(t) else pager.scrollToPage(t) }
                t in sheets.indices
            }
        }
        HorizontalPager(pager, Modifier.fillMaxSize(), reverseLayout = Prefs.rtl, beyondViewportPageCount = 1, pageSpacing = Prefs.gap.dp, userScrollEnabled = !zoomed) { n ->
            val current = pager.settledPage == n
            Zoomable(current, w, h, ctl, double, touch, { if (current) zoomed = it }) {
                val order = if (Prefs.rtl) sheets[n].reversed() else sheets[n]
                Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
                    order.forEach { i ->
                        PageImage(b, i, w / order.size, if (Prefs.fit == "width") Int.MAX_VALUE else h, playing = abs(pager.currentPage - n) <= 0)
                    }
                }
            }
        }
    }
}

/** 두 손가락 확대, 두 번 탭 확대, 확대 중 이동. 화면보다 긴 내용은 확대하지 않아도 위아래로 움직인다. */
@Composable
private fun Zoomable(current: Boolean, w: Int, h: Int, ctl: Ctl, double: Boolean, touch: (Int, Offset) -> Unit, onZoom: (Boolean) -> Unit, content: @Composable () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var off by remember { mutableStateOf(Offset.Zero) }
    var contentH by remember { mutableIntStateOf(h) }
    val scope = rememberCoroutineScope()
    val touchNow by rememberUpdatedState(touch)
    fun clamp(o: Offset, s: Float): Offset {
        val x = (w * s - w).coerceAtLeast(0f) / 2
        val y = (contentH * s - h).coerceAtLeast(0f) / 2
        return Offset(o.x.coerceIn(-x, x), o.y.coerceIn(-y, y))
    }
    fun set(s: Float, center: Offset, pan: Offset) {
        val n = s.coerceIn(1f, 6f)
        val c = center - Offset(w / 2f, h / 2f)
        off = clamp((off - c) * (n / scale) + c + pan, n)
        scale = n
        onZoom(n > 1.01f)
    }
    if (current) SideEffect {
        ctl.scroll = { d ->
            val lim = (contentH * scale - h).coerceAtLeast(0f) / 2
            if (lim < 1f || (if (d > 0) off.y <= 1 - lim else off.y >= lim - 1)) false
            else {
                val to = clamp(Offset(off.x, off.y - d * h * Prefs.scrollPart / 100f), scale).y
                scope.launch { if (Prefs.animatePage) androidx.compose.animation.core.animate(off.y, to) { v, _ -> off = Offset(off.x, v) } else off = Offset(off.x, to) }
                true
            }
        }
        ctl.zoom = { f, at ->
            val to = if (f != null) (scale * f).coerceIn(1f, 6f) else if (scale > 1.01f) 1f else 2.5f
            val p = at ?: Offset(w / 2f, h / 2f)
            scope.launch { androidx.compose.animation.core.animate(scale, to) { v, _ -> set(v, p, Offset.Zero) } }
        }
        ctl.pan = { off = clamp(off - it, scale) }
    }
    LaunchedEffect(current) { if (!current) { scale = 1f; off = Offset(0f, (contentH - h).coerceAtLeast(0) / 2f) } }
    LaunchedEffect(contentH) { if (scale == 1f) off = Offset(0f, (contentH - h).coerceAtLeast(0) / 2f) }
    Box(
        Modifier.fillMaxSize().clipToBounds()
            .pointerInput(double) {
                detectTapGestures(onDoubleTap = if (double) ({ touchNow(Touch.DOUBLE, it) }) else null, onLongPress = { touchNow(Touch.LONG, it) }, onTap = { touchNow(Touch.TAP, it) })
            }
            .pointerInput(w, h) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var panning = false
                    var moved = Offset.Zero
                    do {
                        val e = awaitPointerEvent()
                        val fingers = e.changes.count { it.pressed }
                        val pan = e.calculatePan()
                        if (fingers >= 2) {
                            set(scale * e.calculateZoom(), e.calculateCentroid(), pan); panning = true
                            e.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (fingers == 1) {
                            moved += pan
                            val tall = contentH * scale > h + 1
                            if (!panning && moved.getDistance() > viewConfiguration.touchSlop) panning = scale > 1.01f || (tall && abs(moved.y) > abs(moved.x))
                            if (panning) { off = clamp(off + pan, scale); e.changes.forEach { it.consume() } }
                        }
                    } while (e.changes.any { it.pressed })
                }
            },
        Alignment.Center,
    ) {
        Box(Modifier.wrapContentHeight(unbounded = true).graphicsLayer { scaleX = scale; scaleY = scale; translationX = off.x; translationY = off.y }
            .onSizeChanged { contentH = it.height }) { content() }
    }
}

@Composable
private fun PageImage(b: OpenBook, i: Int, maxW: Int, maxH: Int, playing: Boolean) {
    val ctx = LocalContext.current
    val den = androidx.compose.ui.platform.LocalDensity.current
    var retry by remember { mutableIntStateOf(0) }
    val info by produceState(b.cached(i)?.let { Result.success(it) }, b, i, retry) {
        if (value?.isSuccess != true) value = withContext(Dispatchers.IO) { runCatching { b.info(i) } }
    }
    val r = info
    LaunchedEffect(r) { r?.exceptionOrNull()?.let { failed("쪽 열기", it, listOf(b.item, Item(b.book.pages[i], b.book.pages[i], false))) } }
    val blank = with(den) { Modifier.size(maxW.toDp(), (if (maxH == Int.MAX_VALUE) maxW * 1.4f else minOf(maxH.toFloat(), maxW * 1.4f)).toDp()) }
    when {
        r == null -> Box(blank, Alignment.Center) { CircularProgressIndicator() }
        r.isFailure -> Column(blank, Arrangement.Center, Alignment.CenterHorizontally) {
            Text("${i + 1}쪽을 열지 못했습니다\n${message(r.exceptionOrNull()!!)}", color = Color.Gray); TextButton({ retry++ }) { Text("다시 시도") }
        }
        else -> {
            val p = r.getOrThrow()
            val turn = Prefs.turn; val side = turn % 2 == 1
            val s = minOf(maxW / (if (side) p.h else p.w).toFloat(), if (maxH == Int.MAX_VALUE) Float.MAX_VALUE else maxH / (if (side) p.w else p.h).toFloat())
            // 돌린 이미지는 바깥 상자가 돌린 뒤의 자리를 차지하고, 안쪽은 원래 모양 그대로 그린 다음 돌린다
            val flip = Prefs.flip
            Box(with(den) { Modifier.size(((if (side) p.h else p.w) * s).toDp(), ((if (side) p.w else p.h) * s).toDp()) }.then(if (flip) Modifier.graphicsLayer { scaleX = -1f } else Modifier), Alignment.Center) {
            val mod = with(den) { Modifier.requiredSize((p.w * s).toDp(), (p.h * s).toDp()) }.then(if (turn != 0) Modifier.graphicsLayer { rotationZ = turn * 90f } else Modifier)
            val cf = colorFilter()
            when {
                p.tall -> Tiles(b, i, p, mod, cf)
                // 보이는 페이지의 움짤만 재생해서 끊김을 막는다
                p.animated && !playing -> Box(mod)
                else -> AsyncImage(remember(b, i, Prefs.crop, Prefs.sharp) { request(ctx, b, i) }, "${i + 1}쪽", Images.loader, mod, contentScale = ContentScale.Fit, colorFilter = cf)
            }
            }
        }
    }
}

private fun colorFilter(): ColorFilter? {
    var m = when (Prefs.filter) {
        "gray" -> ColorMatrix().apply { setToSaturation(0f) }.values
        "invert" -> floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)
        "sepia" -> floatArrayOf(.393f, .769f, .189f, 0f, 0f, .349f, .686f, .168f, 0f, 0f, .272f, .534f, .131f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        else -> null
    }
    if (Prefs.contrast != 0 || Prefs.light != 0) m = tone(m ?: ColorMatrix().values, Prefs.contrast, Prefs.light)
    return m?.let { ColorFilter.colorMatrix(ColorMatrix(it)) }
}

/** 색 행렬에 대비와 밝기를 더한다. 대비는 중간 회색을 기준으로 벌린다. */
fun tone(m: FloatArray, contrast: Int, light: Int): FloatArray {
    val k = 1f + contrast / 100f
    val add = 127.5f * (1 - k) + light * 2.55f
    return FloatArray(20) { i -> if (i >= 15) m[i] else m[i] * k + if (i % 5 == 4) add else 0f }
}

/** 아주 긴 웹툰 이미지는 텍스처 한도를 넘으므로 잘라서 원본 화질로 그린다. */
@Composable
private fun Tiles(b: OpenBook, i: Int, p: PageInfo, mod: Modifier, cf: ColorFilter?) {
    val step = 2048
    Column(mod) {
        for (y in 0 until p.h step step) {
            val len = minOf(step, p.h - y)
            val bmp by produceState<ImageBitmap?>(null, b, i, y) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = b.bytes(i)
                        @Suppress("DEPRECATION")
                        val d = (if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(bytes, 0, bytes.size) else BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false))!!
                        try { d.decodeRegion(Rect(0, y, p.w, y + len), BitmapFactory.Options().apply { inSampleSize = if (p.w > 3000) 2 else 1 }).asImageBitmap() } finally { d.recycle() }
                    }.getOrNull()
                }
            }
            Box(Modifier.fillMaxWidth().weight(len.toFloat())) { bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = cf) } }
        }
    }
}

@Composable
private fun Webtoon(b: OpenBook, page: Int, jump: Int?, jumped: () -> Unit, h: Int, onPage: (Int) -> Unit, ctl: Ctl, double: Boolean, touch: (Int, Offset) -> Unit) {
    val list = rememberLazyListState(page)
    val scope = rememberCoroutineScope()
    var zoom by remember { mutableFloatStateOf(1f) }
    val side = rememberScrollState()
    val touchNow by rememberUpdatedState(touch)
    LaunchedEffect(list) {
        snapshotFlow { val v = list.layoutInfo.visibleItemsInfo; if (!list.canScrollForward && v.isNotEmpty()) v.last().index else v.firstOrNull { it.offset + it.size > h / 3 }?.index }
            .distinctUntilChanged().collect { it?.let(onPage) }
    }
    LaunchedEffect(jump) { jump?.let { list.scrollToItem(it); jumped() } }
    SideEffect {
        ctl.can = { d -> if (d > 0) list.canScrollForward else list.canScrollBackward }
        ctl.turn = { d ->
            val more = ctl.can(d); val by = d * h * Prefs.scrollPart / 100f
            if (more) scope.launch { if (Prefs.animatePage) list.animateScrollBy(by) else list.scrollBy(by) }
            more
        }
        ctl.scroll = ctl.turn
        ctl.zoom = { f, _ -> zoom = if (f != null) (zoom * f).coerceIn(1f, 3f) else if (zoom > 1.01f) 1f else 2f }
        ctl.pan = { list.dispatchRawDelta(it.y); side.dispatchRawDelta(it.x) }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (e.changes.count { it.pressed } >= 2) { zoom = (zoom * e.calculateZoom()).coerceIn(1f, 3f); e.changes.forEach { it.consume() } }
                    } while (e.changes.any { it.pressed })
                }
            }
            .pointerInput(double) { detectTapGestures(onDoubleTap = if (double) ({ touchNow(Touch.DOUBLE, it) }) else null, onLongPress = { touchNow(Touch.LONG, it) }, onTap = { touchNow(Touch.TAP, it) }) }
            .then(if (zoom > 1.01f) Modifier.horizontalScroll(side) else Modifier),
    ) {
        val w = (LocalView.current.width * zoom).toInt()
        val den = androidx.compose.ui.platform.LocalDensity.current
        LazyColumn(Modifier.width(with(den) { w.toDp() }).fillMaxHeight(), list, verticalArrangement = Arrangement.spacedBy(Prefs.gap.dp)) {
            items(b.book.pages.size, key = { it }) { PageImage(b, it, w, Int.MAX_VALUE, true) }
        }
    }
}

/** 왼쪽 가장자리를 위아래로 밀어 밝기 조절 */
@Composable
private fun EdgeBrightness(mod: Modifier, touch: (Int, Offset) -> Unit) {
    val touchNow by rememberUpdatedState(touch)
    var shown by remember { mutableStateOf(false) }
    Box(mod.fillMaxHeight(.7f)) {
        Box(Modifier.width(22.dp).fillMaxHeight().pointerInput(Unit) { detectTapGestures(onTap = { touchNow(Touch.TAP, it) }) }.pointerInput(Unit) {
            var v = 0f
            detectVerticalDragGestures(onDragStart = { v = (if (Prefs.brightness < 0) 50 else Prefs.brightness).toFloat(); shown = true }, onDragEnd = { shown = false }, onDragCancel = { shown = false }) { c, d ->
                c.consume(); v = (v - d / size.height * 130).coerceIn(0f, 100f); Prefs.brightness = v.toInt()
            }
        })
        if (shown) Text("밝기 ${Prefs.brightness}%", Modifier.align(Alignment.Center).padding(start = 40.dp).background(Color(0xCC1F191C), CircleShape).padding(16.dp, 8.dp), Color.White)
    }
}
