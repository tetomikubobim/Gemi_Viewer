package com.gemi.viewer

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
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
import com.gemi.viewer.data.Prefs
import com.gemi.viewer.ui.*

class MainActivity : ComponentActivity() {
    private val app: AppState by viewModels()
    private var allowed by mutableStateOf(false)
    private var skipped by mutableStateOf(false)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        app.askPermission = ::ask
        setContent {
            val dark = Prefs.theme == "dark" || (Prefs.theme == "system" && isSystemInDarkTheme())
            LaunchedEffect(dark) {
                val t = android.graphics.Color.TRANSPARENT
                val s = if (dark) androidx.activity.SystemBarStyle.dark(t) else androidx.activity.SystemBarStyle.light(t, t)
                enableEdgeToEdge(s, s)
            }
            GemiTheme(dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (allowed || skipped) Root(app) { finish() } else Permission(::ask) { skipped = true; app.reset(Screen.Network) }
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

    private fun ask() {
        if (Build.VERSION.SDK_INT >= 30) startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        else requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
    }

    override fun onKeyDown(k: Int, e: KeyEvent) = app.keyHandler?.invoke(k) == true || super.onKeyDown(k, e)
    override fun onKeyUp(k: Int, e: KeyEvent) =
        (app.keyHandler != null && Prefs.volumeKeys && (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN)) || super.onKeyUp(k, e)
}

@Composable
private fun Permission(ask: () -> Unit, skip: () -> Unit) = Column(Modifier.fillMaxSize().systemBarsPadding().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Logo(132.dp)
    Text("Gemi Viewer", Modifier.padding(top = 24.dp), style = MaterialTheme.typography.headlineMedium)
    Text("폰에 있는 책을 읽고 정리하려면\n모든 파일 접근 권한이 필요합니다", Modifier.padding(0.dp, 12.dp, 0.dp, 32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, lineHeight = 24.sp)
    Button(ask, Modifier.fillMaxWidth().height(52.dp)) { Text("권한 허용하기") }
    TextButton(skip, Modifier.padding(top = 4.dp)) { Text("네트워크만 쓰기") }
}

@Composable
private fun Root(app: AppState, finish: () -> Unit) {
    val s = app.screen
    val reading = s is Screen.Viewer || s is Screen.Text
    BackHandler { if (!app.goBack()) finish() }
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
