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
import androidx.compose.ui.input.pointer.pointerInput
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
import com.gemi.viewer.data.Db
import com.gemi.viewer.data.Prefs
import com.gemi.viewer.storage.Item
import com.gemi.viewer.storage.Kind
import com.gemi.viewer.storage.Paths
import com.gemi.viewer.storage.Vfs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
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

    LaunchedEffect(s.item.uri) {
        var opened: OpenBook? = null
        try {
            val b = withContext(Dispatchers.IO) { OpenBook(ctx.applicationContext, s.item, Books.open(ctx, s.item)).also { opened = it } }
            if (b.book.pages.isEmpty()) { b.close(); error = "볼 수 있는 이미지가 없습니다" }
            else {
                val saved = withContext(Dispatchers.IO) { Db.progress(s.item.uri)?.page }
                start = (s.page ?: if (s.item.kind == Kind.IMAGE) b.book.pages.indexOf(s.item.name) else if (Prefs.alwaysFirst) 0 else saved ?: 0).coerceIn(b.book.pages.indices)
                open = b
            }
            opened = null
        } catch (e: CancellationException) { throw e } catch (e: Throwable) { error = failed("책 열기", e, s.item) }
        finally { opened?.close() }
    }
    DisposableEffect(open) { val b = open; onDispose { b?.let { Thread { it.close() }.start() } } }
    ViewerWindow()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val b = open
        when {
            error != null -> Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(error!!, color = Color.White); TextButton({ app.back() }) { Text("돌아가기") }
            }
            b == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            else -> key(b) { Reader(app, b, start) }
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
private fun Reader(app: AppState, b: OpenBook, start: Int) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val count = b.book.pages.size
    var page by remember { mutableIntStateOf(start) }
    var bars by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var slideshow by remember { mutableStateOf(false) }
    var jump by remember { mutableStateOf<Int?>(null) }
    /** 한 걸음 움직인다. 더 갈 곳이 없으면 false */
    var turn by remember { mutableStateOf<(Int) -> Boolean>({ false }) }
    var changing by remember { mutableStateOf(false) }

    fun neighbour(step: Int) {
        if (changing) return
        changing = true
        scope.launch {
            val next = runCatching {
                withContext(Dispatchers.IO) {
                    val dir = Paths.parent(b.item.uri) ?: return@withContext null
                    val list = arrange(Vfs.of(dir).list(dir)).filter { if (b.item.isDir) it.isDir else it.kind == Kind.ARCHIVE || it.kind == Kind.PDF }
                    val at = list.indexOfFirst { it.uri == b.item.uri }
                    if (at < 0) null else list.getOrNull(at + step)
                }
            }.getOrNull()
            if (next != null) { app.toast(next.name); app.replace(Screen.Viewer(next, if (step < 0) Int.MAX_VALUE else null)) }
            else { app.toast(if (step > 0) "마지막입니다" else "처음입니다"); slideshow = false }
            changing = false
        }
    }
    fun step(d: Int) {
        if (turn(d)) return
        if (Prefs.autoNext && b.item.kind != Kind.IMAGE) neighbour(d) else { app.toast(if (d > 0) "마지막 페이지입니다" else "첫 페이지입니다"); slideshow = false }
    }

    LaunchedEffect(page) {
        if (b.item.kind != Kind.IMAGE) withContext(Dispatchers.IO) { Db.saveProgress(b.item, page, count) }
        // 다음 두 장과 이전 한 장을 미리 준비
        for (i in listOf(page + 1, page + 2, page - 1)) if (i in 0 until count) {
            val animated = withContext(Dispatchers.IO) { runCatching { b.info(i) }.getOrNull()?.animated } ?: continue
            if (!animated && Prefs.mode == "page") Images.loader.enqueue(request(ctx, b, i))
        }
    }
    LaunchedEffect(slideshow) { while (slideshow) { delay(Prefs.slideSeconds * 1000L); step(1) } }
    DisposableEffect(Unit) {
        app.keyHandler = { k ->
            when (k) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> if (Prefs.volumeKeys) { step(1); true } else false
                KeyEvent.KEYCODE_VOLUME_UP -> if (Prefs.volumeKeys) { step(-1); true } else false
                KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_SPACE -> { step(1); true }
                KeyEvent.KEYCODE_PAGE_UP -> { step(-1); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { step(if (Prefs.rtl) -1 else 1); true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { step(if (Prefs.rtl) 1 else -1); true }
                else -> false
            }
        }
        onDispose { app.keyHandler = null }
    }
    BackHandler(bars || slideshow) { bars = false; slideshow = false }

    val bg = when (Prefs.background) { "white" -> Color.White; "gray" -> Color(0xFF303030); else -> Color.Black }
    BoxWithConstraints(Modifier.fillMaxSize().background(bg)) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        fun tap(o: Offset) {
            if (bars || slideshow) { bars = !bars && !slideshow; slideshow = false; return }
            if (!Prefs.tapZones) { bars = true; return }
            when {
                Prefs.mode == "webtoon" -> if (o.y < h * .25f) step(-1) else if (o.y > h * .75f) step(1) else bars = true
                o.x < w * .3f -> step(if (Prefs.rtl) 1 else -1)
                o.x > w * .7f -> step(if (Prefs.rtl) -1 else 1)
                else -> bars = true
            }
        }
        if (Prefs.mode == "webtoon") Webtoon(b, page, jump, { jump = null }, h, { page = it }, { turn = it }, ::tap)
        else Paged(b, page, w, h, jump, { jump = null }, { page = it }, { turn = it }, ::tap)

        if (Prefs.edgeBrightness) EdgeBrightness(Modifier.align(Alignment.CenterStart)) { tap(Offset(it.x, it.y + h * .15f)) }
        if (Prefs.showInfo && !bars) Text("${page + 1} / $count", Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).background(Color(0x80171215), CircleShape).padding(10.dp, 3.dp), Color(0xE6FFFFFF), 11.sp)

        AnimatedVisibility(bars, Modifier.align(Alignment.TopCenter), fadeIn() + slideInVertically { -it }, fadeOut() + slideOutVertically { -it }) {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xF21F191C)),
                navigationIcon = { IconButton({ app.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로") } },
                title = { Column { Text(b.item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp); Text(b.book.pages[page].substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                actions = {
                    IconButton({ app.io("북마크에 추가했습니다") { Db.addBookmark(b.item, page) } }) { Icon(Icons.Rounded.BookmarkAdd, "북마크 추가") }
                    IconButton({ bars = false; slideshow = true }) { Icon(Icons.Rounded.Slideshow, "슬라이드쇼") }
                    IconButton({ sheet = "options" }) { Icon(Icons.Rounded.Tune, "보기 설정") }
                })
        }
        AnimatedVisibility(bars, Modifier.align(Alignment.BottomCenter), fadeIn() + slideInVertically { it }, fadeOut() + slideOutVertically { it }) {
            Surface(shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = Color(0xF21F191C)) {
                Column(Modifier.navigationBarsPadding().padding(16.dp, 12.dp, 16.dp, 8.dp)) {
                    var drag by remember { mutableStateOf<Float?>(null) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${(drag?.roundToInt() ?: page) + 1}", Modifier.widthIn(min = 32.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                        // 오른쪽에서 왼쪽으로 읽을 때는 슬라이더 방향도 맞춘다
                        CompositionLocalProvider(LocalLayoutDirection provides if (Prefs.rtl && Prefs.mode == "page") LayoutDirection.Rtl else LayoutDirection.Ltr) {
                            Slider(drag ?: page.toFloat(), { drag = it }, Modifier.weight(1f).padding(horizontal = 8.dp), enabled = count > 1, valueRange = 0f..(count - 1).coerceAtLeast(1).toFloat(),
                                onValueChangeFinished = { drag?.let { jump = it.roundToInt().coerceIn(0, count - 1) }; drag = null })
                        }
                        Text("$count", Modifier.widthIn(min = 32.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        "options" -> ModalBottomSheet({ sheet = null }) { ViewerOptions() }
        "grid" -> ModalBottomSheet({ sheet = null }, sheetState = rememberModalBottomSheetState(true)) {
            LazyVerticalGrid(GridCells.Adaptive(88.dp), state = rememberLazyGridState((page - 4).coerceAtLeast(0)), contentPadding = PaddingValues(12.dp, 0.dp, 12.dp, 24.dp)) {
                items(count) { i ->
                    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { jump = i; sheet = null; bars = false }.background(if (i == page) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        AsyncImage(ImageRequest.Builder(ctx).data(Page(b, i)).memoryCacheKey("t:${b.session}#$i").size(240, 340).build(), null, Images.loader, Modifier.fillMaxWidth().aspectRatio(.72f).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                        Text("${i + 1}", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

private fun request(c: android.content.Context, b: OpenBook, i: Int) = ImageRequest.Builder(c).data(Page(b, i))
    .size(2160, 4096).scale(Scale.FIT).precision(Precision.INEXACT)
    .apply {
        val crop = Prefs.crop && b.cached(i)?.animated == false
        memoryCacheKey("${b.session}#$i${if (crop) "c" else ""}")
        if (crop) transformations(CropBorders)
    }.build()

@Composable
private fun Paged(b: OpenBook, page: Int, w: Int, h: Int, jump: Int?, jumped: () -> Unit, onPage: (Int) -> Unit, turner: ((Int) -> Boolean) -> Unit, tap: (Offset) -> Unit) {
    val pageNow by rememberUpdatedState(page)
    val double = Prefs.spread == "on" || (Prefs.spread == "auto" && w > h)
    val sheets = remember(double, Prefs.coverAlone) { spreads(b.book.pages.size, double, Prefs.coverAlone) }
    fun at(p: Int) = sheets.indexOfFirst { p in it }.coerceAtLeast(0)
    key(sheets) {
        val pager = rememberPagerState(at(page)) { sheets.size }
        val scope = rememberCoroutineScope()
        var zoomed by remember { mutableStateOf(false) }
        LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.distinctUntilChanged().collect { zoomed = false; if (pageNow !in sheets[it]) onPage(sheets[it].first()) } }
        LaunchedEffect(jump) { jump?.let { pager.scrollToPage(at(it)); jumped() } }
        SideEffect {
            turner { d ->
                val t = pager.targetPage + d
                if (t in sheets.indices) scope.launch { if (Prefs.animatePage) pager.animateScrollToPage(t) else pager.scrollToPage(t) }
                t in sheets.indices
            }
        }
        HorizontalPager(pager, Modifier.fillMaxSize(), reverseLayout = Prefs.rtl, beyondViewportPageCount = 1, pageSpacing = Prefs.gap.dp, userScrollEnabled = !zoomed) { n ->
            val current = pager.settledPage == n
            Zoomable(current, w, h, tap, { if (current) zoomed = it }) {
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
private fun Zoomable(current: Boolean, w: Int, h: Int, tap: (Offset) -> Unit, onZoom: (Boolean) -> Unit, content: @Composable () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var off by remember { mutableStateOf(Offset.Zero) }
    var contentH by remember { mutableIntStateOf(h) }
    val scope = rememberCoroutineScope()
    val tapNow by rememberUpdatedState(tap)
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
    LaunchedEffect(current) { if (!current) { scale = 1f; off = Offset(0f, (contentH - h).coerceAtLeast(0) / 2f) } }
    LaunchedEffect(contentH) { if (scale == 1f) off = Offset(0f, (contentH - h).coerceAtLeast(0) / 2f) }
    Box(
        Modifier.fillMaxSize().clipToBounds()
            .pointerInput(Prefs.doubleTapZoom) {
                detectTapGestures(
                    onDoubleTap = if (Prefs.doubleTapZoom) { p -> scope.launch {
                        val from = scale; val to = if (scale > 1.01f) 1f else 2.5f
                        androidx.compose.animation.core.animate(from, to) { v, _ -> set(v, p, Offset.Zero) }
                    } } else null,
                    onTap = { tapNow(it) })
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
            val s = minOf(maxW / p.w.toFloat(), if (maxH == Int.MAX_VALUE) Float.MAX_VALUE else maxH / p.h.toFloat())
            val mod = with(den) { Modifier.size((p.w * s).toDp(), (p.h * s).toDp()) }
            val cf = colorFilter()
            when {
                p.tall -> Tiles(b, i, p, mod, cf)
                // 보이는 페이지의 움짤만 재생해서 끊김을 막는다
                p.animated && !playing -> Box(mod)
                else -> AsyncImage(remember(b, i, Prefs.crop) { request(ctx, b, i) }, "${i + 1}쪽", Images.loader, mod, contentScale = ContentScale.Fit, colorFilter = cf)
            }
        }
    }
}

private fun colorFilter(): ColorFilter? = when (Prefs.filter) {
    "gray" -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    "invert" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)))
    "sepia" -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(.393f, .769f, .189f, 0f, 0f, .349f, .686f, .168f, 0f, 0f, .272f, .534f, .131f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    else -> null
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
private fun Webtoon(b: OpenBook, page: Int, jump: Int?, jumped: () -> Unit, h: Int, onPage: (Int) -> Unit, turner: ((Int) -> Boolean) -> Unit, tap: (Offset) -> Unit) {
    val list = rememberLazyListState(page)
    val scope = rememberCoroutineScope()
    var zoom by remember { mutableFloatStateOf(1f) }
    val side = rememberScrollState()
    val tapNow by rememberUpdatedState(tap)
    LaunchedEffect(list) {
        snapshotFlow { val v = list.layoutInfo.visibleItemsInfo; if (!list.canScrollForward && v.isNotEmpty()) v.last().index else v.firstOrNull { it.offset + it.size > h / 3 }?.index }
            .distinctUntilChanged().collect { it?.let(onPage) }
    }
    LaunchedEffect(jump) { jump?.let { list.scrollToItem(it); jumped() } }
    SideEffect {
        turner { d ->
            val more = if (d > 0) list.canScrollForward else list.canScrollBackward
            if (more) scope.launch { if (Prefs.animatePage) list.animateScrollBy(d * h * .8f) else list.scrollBy(d * h * .8f) }
            more
        }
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
            .pointerInput(Unit) { detectTapGestures(onTap = { tapNow(it) }) }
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
private fun EdgeBrightness(mod: Modifier, tap: (Offset) -> Unit) {
    val tapNow by rememberUpdatedState(tap)
    var shown by remember { mutableStateOf(false) }
    Box(mod.fillMaxHeight(.7f)) {
        Box(Modifier.width(22.dp).fillMaxHeight().pointerInput(Unit) { detectTapGestures { tapNow(it) } }.pointerInput(Unit) {
            var v = 0f
            detectVerticalDragGestures(onDragStart = { v = (if (Prefs.brightness < 0) 50 else Prefs.brightness).toFloat(); shown = true }, onDragEnd = { shown = false }, onDragCancel = { shown = false }) { c, d ->
                c.consume(); v = (v - d / size.height * 130).coerceIn(0f, 100f); Prefs.brightness = v.toInt()
            }
        })
        if (shown) Text("밝기 ${Prefs.brightness}%", Modifier.align(Alignment.Center).padding(start = 40.dp).background(Color(0xCC1F191C), CircleShape).padding(16.dp, 8.dp), Color.White)
    }
}
