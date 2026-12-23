package com.gemi.viewer

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.app.KeyguardManager
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gemi.viewer.data.Keys
import com.gemi.viewer.data.Pad
import com.gemi.viewer.data.Update
import androidx.compose.ui.geometry.Offset
import com.gemi.viewer.data.Prefs
import com.gemi.viewer.data.Redact
import com.gemi.viewer.data.Report
import com.gemi.viewer.ui.*

class MainActivity : ComponentActivity() {
    private val app: AppState by viewModels()
    private var allowed by mutableStateOf(false)
    private var skipped by mutableStateOf(false)
    private var locked by mutableStateOf(false)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        app.askPermission = ::askStorage
        locked = Prefs.appLock
        if (b == null) fromNotice(intent)
        setContent {
            val dark = Prefs.theme == "dark" || (Prefs.theme == "system" && isSystemInDarkTheme())
            LaunchedEffect(dark) {
                val t = android.graphics.Color.TRANSPARENT
                val s = if (dark) androidx.activity.SystemBarStyle.dark(t) else androidx.activity.SystemBarStyle.light(t, t)
                enableEdgeToEdge(s, s)
            }
            // 최근 앱 화면에 내용이 보이지 않게
            LaunchedEffect(Prefs.appLock) { if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!Prefs.appLock) }
            GemiTheme(dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (locked) { LockScreen(::unlock); LaunchedEffect(Unit) { unlock() } }
                    else if (allowed || skipped) Root(app) { finish() } else Permission(::askStorage) { skipped = true; app.reset(Screen.Network) }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val now = storageAllowed(this)
        if (now && !allowed) app.revision++
        allowed = now
    }

    override fun onDestroy() { app.askPermission = {}; super.onDestroy() }

    private fun askStorage() {
        if (Build.VERSION.SDK_INT >= 30) startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        else requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
    }

    // ---- 게임패드와 키 ----

    private val hand = android.os.Handler(android.os.Looper.getMainLooper())
    private val pad = Pad { code, repeat -> app.keyHandler?.invoke(code, repeat) == true }
    private val again = object : Runnable { override fun run() { if (pad.tilted) { pad.repeatAxes(); hand.postDelayed(this, 250) } } }

    // 화면 요소가 십자키를 먼저 가져가지 않도록 가장 앞에서 받는다
    private val held = mutableSetOf<Int>()
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val k = if (e.keyCode == KeyEvent.KEYCODE_UNKNOWN && e.scanCode > 0) Keys.SCAN + e.scanCode else e.keyCode
        // 누를 때 처리한 키는 뗄 때까지 삼킨다. 그사이 화면이 바뀌면 뒤에 있는 버튼이 눌린다.
        if (app.keyHandler == null && k in held) { if (e.action == KeyEvent.ACTION_UP) { held -= k; pad.reset() }; return true }
        if (app.keyHandler != null && k != KeyEvent.KEYCODE_BACK && e.action != KeyEvent.ACTION_MULTIPLE && pad.key(k, e.action == KeyEvent.ACTION_DOWN, e.repeatCount > 0)) { if (e.action == KeyEvent.ACTION_DOWN) held += k else held -= k; return true }
        if (app.keyHandler == null && !locked && (allowed || skipped) && (k == KeyEvent.KEYCODE_BUTTON_L1 || k == KeyEvent.KEYCODE_BUTTON_R1)) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) app.shiftTab(if (k == KeyEvent.KEYCODE_BUTTON_R1) 1 else -1)
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.action != MotionEvent.ACTION_MOVE || app.keyHandler == null || app.padPass) { release(); return super.onGenericMotionEvent(e) }
        fun v(a: Int) = e.getAxisValue(a)
        val was = pad.tilted
        pad.axis(v(MotionEvent.AXIS_HAT_X), KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
        pad.axis(v(MotionEvent.AXIS_HAT_Y), KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)
        pad.axis(v(MotionEvent.AXIS_X), Keys.LS_LEFT, Keys.LS_RIGHT)
        pad.axis(v(MotionEvent.AXIS_Y), Keys.LS_UP, Keys.LS_DOWN)
        pad.axis(maxOf(v(MotionEvent.AXIS_LTRIGGER), v(MotionEvent.AXIS_BRAKE)), null, KeyEvent.KEYCODE_BUTTON_L2)
        pad.axis(maxOf(v(MotionEvent.AXIS_RTRIGGER), v(MotionEvent.AXIS_GAS)), null, KeyEvent.KEYCODE_BUTTON_R2)
        val x = v(MotionEvent.AXIS_Z); val y = v(MotionEvent.AXIS_RZ)
        if (Prefs.stickScroll && !app.capturing) app.stick = if (x * x + y * y < .04f) Offset.Zero else Offset(x, y)
        else { pad.axis(x, Keys.RS_LEFT, Keys.RS_RIGHT); pad.axis(y, Keys.RS_UP, Keys.RS_DOWN) }
        if (pad.tilted && !was) { hand.removeCallbacks(again); hand.postDelayed(again, 450) }
        return true
    }
    private fun release() { pad.reset(); hand.removeCallbacks(again); app.stick = Offset.Zero }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (!has) { release(); held.clear() } }

    // ---- 앱 잠금 ----

    private var left = 0L
    private fun unlock() {
        @Suppress("DEPRECATION")
        val i = getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent("Gemi Viewer", "잠금을 풀어 주세요")
        if (i == null) locked = false else ask.launch(i) // 기기 잠금을 없앴으면 막을 방법이 없다
    }
    private val ask = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { if (it.resultCode == RESULT_OK) { locked = false; left = 0 } }
    override fun onStop() { super.onStop(); if (com.gemi.viewer.data.Sync.dirty) com.gemi.viewer.data.Sync.soon(); if (!isChangingConfigurations && !locked) left = SystemClock.elapsedRealtime() }
    override fun onStart() {
        super.onStart()
        com.gemi.viewer.data.Sync.soon()
        if (Prefs.appLock && left > 0 && SystemClock.elapsedRealtime() - left > 60_000) locked = true
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); fromNotice(i) }
    private fun fromNotice(i: Intent?) { if (i?.getBooleanExtra("update", false) == true) { i.removeExtra("update"); if (Update.latest != null) Update.show = true else app.checkUpdate() } }
}

@Composable
private fun Permission(ask: () -> Unit, skip: () -> Unit) = Column(Modifier.fillMaxSize().systemBarsPadding().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Logo(132.dp)
    Text("Gemi Viewer", Modifier.padding(top = 24.dp), style = MaterialTheme.typography.headlineMedium)
    Text("기기에 있는 책을 읽고 정리하려면\n모든 파일 접근 권한이 필요합니다", Modifier.padding(0.dp, 12.dp, 0.dp, 32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, lineHeight = 24.sp)
    Button(ask, Modifier.widthIn(max = 420.dp).fillMaxWidth().height(52.dp)) { Text("권한 허용하기") }
    TextButton(skip, Modifier.padding(top = 4.dp)) { Text("네트워크만 쓰기") }
}

@Composable
private fun Root(app: AppState, finish: () -> Unit) {
    val s = app.screen
    val reading = s is Screen.Viewer || s is Screen.Text
    BackHandler { if (!app.goBack()) finish() }
    SideEffect {
        Report.screen = where(s)
        Report.names = Redact.parts(when (s) { is Screen.Shelf -> s.uri; is Screen.Files -> s.uri; is Screen.Viewer -> s.item.uri; is Screen.Text -> s.item.uri; else -> null })
    }
    if (!reading) UpdateDialog(app)
    // 책을 덮으면 읽던 위치를 바로 보낸다
    LaunchedEffect(reading) { if (!reading && com.gemi.viewer.data.Sync.dirty) com.gemi.viewer.data.Sync.soon() }
    if (Build.VERSION.SDK_INT >= 33 && Update.reachable && Prefs.autoUpdate && !Update.asked && !Update.show) {
        val push = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(Unit) { Update.asked = true; push.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
    if (Report.unseen && !reading) AlertDialog({ Report.seen() }, title = { Text("지난번에 앱이 갑자기 종료됐습니다") }, text = { Text("오류 로그를 저장해 뒀습니다. 내용을 확인하고 깃헙 이슈로 보낼 수 있습니다.") },
        confirmButton = { TextButton({ Report.seen(); app.go(Screen.Reports) }) { Text("로그 보기") } }, dismissButton = { TextButton({ Report.seen() }) { Text("닫기") } })
    Column {
        Box(Modifier.weight(1f).then(if (reading) Modifier else Modifier.consumeWindowInsets(WindowInsets.navigationBars))) {
            val holder = rememberSaveableStateHolder()
            holder.SaveableStateProvider("${app.stack.size}$s") {
                when (s) {
                    is Screen.Shelf -> Browser(app, s.uri, true)
                    is Screen.Files -> Browser(app, s.uri, false)
                    Screen.Authors -> AuthorsScreen(app)
                    is Screen.Author -> AuthorScreen(app, s.name)
                    Screen.Network -> NetworkScreen(app)
                    Screen.More -> MoreScreen(app)
                    Screen.Reports -> ReportsScreen(app)
                    Screen.Controls -> ControlsScreen(app)
                    Screen.History -> HistoryScreen(app)
                    Screen.Bookmarks -> BookmarksScreen(app)
                    Screen.Settings -> SettingsScreen(app)
                    is Screen.Viewer -> GemiTheme(true) { ViewerScreen(app, s) }
                    is Screen.Text -> TextScreen(app, s.item, s.line)
                }
            }
        }
        if (!reading) {
            app.job?.let { j ->
                Surface(Modifier.padding(12.dp, 8.dp), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.primaryContainer) {
                    Column {
                        Row(Modifier.padding(20.dp, 6.dp, 8.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${j.title} · ${size(j.bytes)}", fontSize = 14.sp)
                                Text(j.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton({ j.cancelled = true }) { Text("취소") }
                        }
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
                    }
                }
            }
            Tabs(app)
        }
    }
}

/** 로그에 남길 화면 이름. 파일 이름은 넣지 않는다. */
private fun where(s: Screen): String {
    fun at(uri: String?) = if (uri != null && com.gemi.viewer.storage.Paths.isNetwork(uri)) " " + uri.substringBefore(':') else ""
    return when (s) {
        is Screen.Shelf -> "책장" + at(s.uri); is Screen.Files -> "탐색기" + at(s.uri)
        Screen.Authors, is Screen.Author -> "작가"; Screen.Network -> "네트워크"; Screen.More -> "더보기"; Screen.Reports -> "오류 로그"; Screen.Controls -> "터치·키 설정"
        Screen.History -> "히스토리"; Screen.Bookmarks -> "북마크"; Screen.Settings -> "설정"
        is Screen.Viewer -> "뷰어 (${s.item.ext.ifEmpty { "폴더" }}${at(s.item.uri)})"; is Screen.Text -> "텍스트" + at(s.item.uri)
    }
}

@Composable
private fun Tabs(app: AppState) = NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
    val root = app.stack.first()
    @Composable fun tab(t: String, on: androidx.compose.ui.graphics.vector.ImageVector, off: androidx.compose.ui.graphics.vector.ImageVector, mine: Boolean, go: () -> Unit) =
        NavigationBarItem(mine, go, { Icon(if (mine) on else off, null) }, label = { Text(t, fontSize = 11.sp, maxLines = 1) })
    tab("책장", Icons.Rounded.CollectionsBookmark, Icons.Outlined.CollectionsBookmark, root is Screen.Shelf) { app.reset(Screen.Shelf(null)) }
    tab("작가", Icons.Rounded.Brush, Icons.Outlined.Brush, root is Screen.Authors) { app.reset(Screen.Authors) }
    // 이미 탐색기에 있으면 맨 위로, 아니면 마지막에 보던 폴더로
    tab("탐색기", Icons.Rounded.Folder, Icons.Outlined.Folder, root is Screen.Files) { app.reset(Screen.Files(if (root is Screen.Files) volumeOf(root.uri) else app.lastLocalFolder())) }
    tab("네트워크", Icons.Rounded.Dns, Icons.Outlined.Dns, root is Screen.Network) { app.reset(Screen.Network) }
    tab("더보기", Icons.Rounded.MoreHoriz, Icons.Outlined.MoreHoriz, root is Screen.More) { app.reset(Screen.More) }
}
