package com.gemi.viewer.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gemi.viewer.book.OpenBook
import com.gemi.viewer.data.Prefs
import com.gemi.viewer.data.Report
import com.gemi.viewer.data.Update
import com.gemi.viewer.storage.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 사용자가 눌러서 확인할 때 */
fun AppState.checkUpdate() = work {
    toast("확인하는 중…")
    try { if (withContext(Dispatchers.IO) { Update.check() } != null) Update.show = true else toast("최신 버전입니다 (${Update.current})") }
    // 토큰이 없거나 틀렸다는 안내는 오류 로그에 남기지 않는다
    catch (e: com.gemi.viewer.storage.StorageException) { toast(message(e)) }
    catch (e: Exception) { toast(failed("업데이트 확인", e, emptyList(), listOf(Update.token))) }
}

@Composable
fun UpdateDialog(app: AppState) {
    val r = Update.latest ?: return
    if (!Update.show) return
    val c = LocalContext.current
    val s = Update.state
    val busy = s is Update.State.Downloading || s is Update.State.Installing
    AlertDialog({ if (!busy) Update.later() }, title = { Text("새 버전 ${r.version}") }, text = {
        Column {
            Text("지금 ${Update.current} · ${size(r.size)}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(plain(r.notes), Modifier.padding(vertical = 12.dp).heightIn(max = 260.dp).verticalScroll(rememberScrollState()), fontSize = 14.sp, lineHeight = 21.sp)
            when (s) {
                is Update.State.Downloading -> { LinearProgressIndicator({ s.part }, Modifier.fillMaxWidth()); Text("받는 중 ${(s.part * 100).toInt()}%", Modifier.padding(top = 6.dp), fontSize = 12.sp) }
                Update.State.Installing -> Text("설치 화면에서 업데이트를 눌러 주세요", fontSize = 13.sp)
                is Update.State.Failed -> Text(s.why, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                Update.State.Idle -> {}
            }
        }
    }, confirmButton = {
        if (!busy) Button({ app.work {
            try { withContext(Dispatchers.IO) { Update.run(c.applicationContext, r) } }
            catch (e: Exception) { Update.state = if (Update.cancelled) Update.State.Idle else Update.State.Failed(failed("업데이트", e, emptyList(), listOf(Update.token))) }
        } }) { Text("업데이트") }
    }, dismissButton = {
        TextButton({ if (busy) { Update.cancelled = true; Update.state = Update.State.Idle; Update.show = false } else { Update.state = Update.State.Idle; Update.later() } }) { Text(if (busy) "취소" else "나중에") }
    })
}

/** 릴리스 설명의 마크다운 기호를 걷어낸다 */
fun plain(md: String) = md.lines().filter { !it.startsWith("SHA-256") }.joinToString("\n") { it.trimStart('#', ' ').replace("**", "").replace("`", "").replace(Regex("^- "), "· ") }.replace(Regex("\n{3,}"), "\n\n").trim()

// ---------- 동기화 ----------

fun AppState.syncNow() = work {
    toast("동기화하는 중…")
    try { com.gemi.viewer.data.Sync.now(); toast("동기화했습니다") }
    catch (e: Exception) { toast("동기화하지 못했습니다: " + failed("동기화", e, listOf(com.gemi.viewer.storage.Item(Prefs.syncFolder, "", true)))) }
}
fun AppState.syncWith(uri: String) { Prefs.syncFolder = uri; syncNow() }

@Composable
fun SyncSettings(app: AppState) = Column {
    val sync = com.gemi.viewer.data.Sync
    if (!sync.on) {
        Text("폰과 태블릿에서 같은 네트워크 폴더를 고르면 읽던 위치가 자동으로 맞춰집니다.\n네트워크 탭에서 폴더를 열고 ⋮ → '읽던 위치 동기화 폴더로 쓰기'를 누르세요.", fontSize = 13.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalButton({ app.reset(Screen.Network) }, Modifier.padding(top = 8.dp)) { Text("네트워크 열기") }
    } else {
        Text(com.gemi.viewer.storage.Vfs.display(Prefs.syncFolder))
        val at = Prefs.syncAt.toLongOrNull()?.let { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(it)) }
        Text(if (sync.running) "동기화하는 중…" else sync.error?.let { "마지막 시도 실패: $it" } ?: at?.let { "마지막 동기화 $it" } ?: "아직 동기화하지 않았습니다", Modifier.padding(top = 2.dp), fontSize = 12.sp, color = if (sync.error != null && !sync.running) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ app.syncNow() }, enabled = !sync.running) { Text("지금 동기화") }
            TextButton({ Prefs.syncFolder = ""; Prefs.syncAt = "" }) { Text("끄기") }
        }
    }
}

@Composable
fun UpdateSettings(app: AppState) {
    val c = LocalContext.current
    var edit by remember { mutableStateOf(false) }
    var has by remember { mutableStateOf(Update.hasToken) }
    Switch("새 버전 자동 확인", Prefs.autoUpdate, "하루에 한 번 확인하고 알림을 보냅니다") { Prefs.autoUpdate = it; Update.schedule(c) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text("깃헙 토큰"); Text(if (has) "저장됨" else "저장소가 비공개일 때만 필요합니다", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        TextButton({ edit = true }) { Text(if (has) "바꾸기" else "넣기") }
    }
    TextButton({ app.checkUpdate() }) { Text("지금 확인 (현재 ${Update.current})") }
    if (edit) {
        var t by remember { mutableStateOf("") }
        AlertDialog({ edit = false }, title = { Text("깃헙 토큰") }, text = {
            Column {
                Text("깃헙 → Settings → Developer settings → Fine-grained tokens에서 이 저장소만 고르고, Contents를 Read-only로 만든 토큰을 넣으세요. 이 기기에 암호화해서 저장합니다.", fontSize = 13.sp, lineHeight = 20.sp)
                OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth().padding(top = 12.dp), singleLine = true, label = { Text("github_pat_…") }, visualTransformation = PasswordVisualTransformation())
            }
        }, confirmButton = { TextButton({ Update.token = t; has = t.isNotBlank(); edit = false; Report.refreshServers(); if (has) app.checkUpdate() }) { Text("저장") } },
            dismissButton = { TextButton({ edit = false }) { Text("취소") } })
    }
}

@Composable
fun LockScreen(open: () -> Unit) = Column(Modifier.fillMaxSize().systemBarsPadding().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
    Logo(120.dp)
    Text("잠겨 있습니다", Modifier.padding(top = 24.dp, bottom = 24.dp), style = MaterialTheme.typography.titleLarge)
    Button(open, Modifier.fillMaxWidth().height(52.dp)) { Text("잠금 풀기") }
}

/** 지금 보는 쪽을 다른 앱으로 보낸다. PDF 쪽은 그림으로 바꾼다. */
fun sharePage(c: Context, b: OpenBook, i: Int): Intent {
    val dir = File(c.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
    val base = Paths.name(b.book.pages[i]).ifEmpty { "page" }.map { if (it in "/\\:*?\"<>|") '_' else it }.joinToString("")
    val drawn = b.book.render(i, 1600)
    val f = File(dir, if (drawn != null) "${base.substringBeforeLast('.')}.png" else base)
    f.outputStream().use { o -> if (drawn != null) drawn.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o) else o.write(b.book.bytes(i)) }
    val uri = androidx.core.content.FileProvider.getUriForFile(c, c.packageName + ".share", f)
    val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "image/*"
    return Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).apply { clipData = android.content.ClipData.newRawUri(null, uri) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
}
