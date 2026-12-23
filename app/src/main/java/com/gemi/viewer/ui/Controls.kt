@file:OptIn(ExperimentalMaterial3Api::class)
package com.gemi.viewer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gemi.viewer.data.*

/** 터치 영역 그림. 설정에서는 눌러서 바꾸고, 뷰어에서는 안내로 겹쳐 보여준다. */
@Composable
fun ZoneMap(layout: Int, mod: Modifier, mirrored: Boolean = false, line: Color, fill: Color, label: ((Int) -> String)? = null, size: TextUnit = 13.sp, color: Color = Color.Unspecified, click: ((Int) -> Unit)? = null) = BoxWithConstraints(mod) {
    val w = maxWidth; val h = maxHeight
    val zones = Touch.layouts[layout]
    // 겹치는 배치는 앞의 칸이 위에 오도록 거꾸로 그린다
    for (i in zones.indices.reversed()) {
        val z = zones[i]
        val left = if (mirrored) 1f - z.r else z.l
        Box(Modifier.offset(w * left, h * z.t).size(w * (z.r - z.l), h * (z.b - z.t)).background(fill).border(Dp.Hairline, line).then(if (click != null) Modifier.clickable { click(i) } else Modifier), Alignment.Center) {
            // 반쪽 칸의 글자가 가운데 칸에 가리지 않도록 바깥쪽으로 민다
            val split = zones.size == 3 && zones[0].l == .3f && i > 0
            val side = z.b - z.t == 1f
            label?.let { f -> Text(f(i), Modifier.padding(2.dp).then(if (!split) Modifier else if (side) Modifier.align(if ((z.l == 0f) != mirrored) Alignment.CenterStart else Alignment.CenterEnd).width(w * .28f) else Modifier.align(if (z.t == 0f) Alignment.TopCenter else Alignment.BottomCenter).padding(vertical = h * .1f)),
                fontSize = size, lineHeight = size * 1.25f, textAlign = TextAlign.Center, color = color) }
        }
    }
}

@Composable
private fun Picker(title: String, now: Act, lens: Boolean, close: () -> Unit, extra: (@Composable () -> Unit)? = null, pick: (Act) -> Unit) = ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true)) {
    LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp)) {
        item { Text(title, Modifier.padding(8.dp, 0.dp, 8.dp, 8.dp), style = MaterialTheme.typography.titleMedium); extra?.invoke() }
        // 돋보기는 손가락으로 끌어야 해서 길게 누르기에만 넣는다
        for ((g, l) in Act.entries.filter { lens || it != Act.LENS }.groupBy { it.group }) {
            item { Text(g, Modifier.padding(8.dp, 14.dp, 8.dp, 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
            items(l) { a ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { pick(a); close() }.background(if (a == now) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).padding(12.dp, 11.dp)) {
                    Text(a.label, Modifier.weight(1f)); if (a == now) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
fun ControlsScreen(app: AppState) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("touch") }
    Page(app, "터치 · 버튼 설정") { m ->
        Column(m) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(16.dp, 0.dp, 16.dp, 8.dp)) {
                listOf("touch" to "터치 영역", "keys" to "게임패드 · 키").forEachIndexed { i, (k, n) -> SegmentedButton(tab == k, { tab = k }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(n) } }
            }
            if (tab == "touch") TouchSettings() else KeySettings(app)
        }
    }
}

@Composable
private fun TouchSettings() {
    val c = MaterialTheme.colorScheme
    var web by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(Prefs.mode == "webtoon") }
    var gesture by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(Touch.TAP) }
    var cell by remember { mutableStateOf<Int?>(null) }
    val layout = Touch.layout(web)
    val acts = Touch.acts(web, gesture)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 24.dp), Arrangement.spacedBy(8.dp)) {
        Group(null, 16.dp) {
            Choice("어디에", if (web) "w" else "p", listOf("p" to "페이지 보기", "w" to "웹툰 보기")) { web = it == "w" }
            Choice("어떻게", "$gesture", listOf("0" to "한 번 탭", "1" to "길게 누르기", "2" to "두 번 탭")) { gesture = it.toInt() }
            Text("나누는 모양", Modifier.padding(top = 4.dp, bottom = 6.dp), fontSize = 13.sp, color = c.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                Touch.layouts.indices.forEach { i ->
                    ZoneMap(i, Modifier.size(44.dp, 72.dp).clip(RoundedCornerShape(8.dp)).border(if (i == layout) 2.dp else Dp.Hairline, if (i == layout) c.primary else c.outline, RoundedCornerShape(8.dp)).clickable { if (web) Prefs.layoutWeb = i + 1 else Prefs.layoutPage = i + 1 },
                        line = c.outline, fill = if (i == layout) c.primaryContainer else c.surfaceContainerHighest)
                }
            }
        }
        Text(if (gesture == Touch.DOUBLE) "칸을 눌러 동작을 바꾸세요. 두 번 탭을 하나라도 지정하면 한 번 탭이 약간 늦어집니다." else "칸을 눌러 동작을 바꾸세요.", Modifier.padding(8.dp, 4.dp), fontSize = 13.sp, color = c.onSurfaceVariant)
        ZoneMap(layout, Modifier.align(Alignment.CenterHorizontally).widthIn(max = 340.dp).fillMaxWidth().aspectRatio(.66f).clip(RoundedCornerShape(20.dp)), line = c.outline, fill = c.surfaceContainerHigh, label = { acts[it].label }, color = c.onSurface) { cell = it }
        TextButton({ Touch.reset(web, gesture) }, Modifier.align(Alignment.End)) { Text("이 모양을 기본값으로") }
        Group(null, 16.dp) {
            Switch("터치 영역 사용", Prefs.tapZones, "끄면 어디를 눌러도 메뉴가 열립니다") { Prefs.tapZones = it }
            Switch("오른쪽에서 왼쪽으로 읽을 때 좌우 바꾸기", Prefs.mirrorZones, "터치 영역과 ← → 버튼에 함께 적용") { Prefs.mirrorZones = it }
            Number("한 번에 스크롤할 화면 비율(%)", Prefs.scrollPart, 20..100, 5) { Prefs.scrollPart = it }
            Number("돋보기 배율(%)", Prefs.lensZoom, 150..400, 50) { Prefs.lensZoom = it }
        }
    }
    cell?.let { i -> Picker("동작 고르기", acts[i], gesture == Touch.LONG, { cell = null }) { Touch.set(web, gesture, i, it) } }
}

private fun padNames() = android.view.InputDevice.getDeviceIds().toList().mapNotNull { android.view.InputDevice.getDevice(it) }.filter { it.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD) && !it.isVirtual }.map { it.name }

@Composable
private fun KeySettings(app: AppState) {
    val c = MaterialTheme.colorScheme
    var picked by remember { mutableStateOf<Keys.Key?>(null) }
    var listening by remember { mutableStateOf(false) }
    DisposableEffect(listening) {
        if (listening) app.keyHandler = { code, repeat ->
            if (!repeat) { picked = (Keys.pad + Keys.stick + Keys.board + Keys.extra()).find { it.code == code } ?: Keys.Key(code, android.view.KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").replace('_', ' '), Act.NONE); listening = false }
            true
        }
        onDispose { app.keyHandler = null }
    }
    BackHandler(listening) { listening = false }
    var pads by remember { mutableStateOf(padNames()) }
    val input = androidx.compose.ui.platform.LocalContext.current.getSystemService(android.hardware.input.InputManager::class.java)
    DisposableEffect(Unit) {
        val l = object : android.hardware.input.InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) { pads = padNames() }
            override fun onInputDeviceRemoved(id: Int) { pads = padNames() }
            override fun onInputDeviceChanged(id: Int) { pads = padNames() }
        }
        input.registerInputDeviceListener(l, null)
        onDispose { input.unregisterInputDeviceListener(l) }
    }
    @Composable fun row(k: Keys.Key) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { picked = k }.padding(12.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(k.name, Modifier.weight(1f)); Text((Keys.act(k.code) ?: Act.NONE).label, color = if ((Keys.act(k.code) ?: Act.NONE) == Act.NONE) c.outline else c.primary, fontSize = 14.sp)
    }
    LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Surface({ listening = !listening }, shape = RoundedCornerShape(20.dp), color = if (listening) c.primaryContainer else c.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.SportsEsports, null, tint = c.primary)
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(if (listening) "바꿀 버튼을 누르세요…" else "버튼을 눌러서 찾기", fontWeight = FontWeight.Medium)
                        Text(if (pads.isEmpty()) "연결된 게임패드가 없습니다. 표에 없는 버튼도 눌러서 추가할 수 있습니다." else pads.joinToString(), fontSize = 12.sp, lineHeight = 17.sp, color = c.onSurfaceVariant)
                    }
                }
            }
        }
        item { Group("게임패드") { Keys.pad.forEach { row(it) } } }
        item { Group("스틱") {
            Box(Modifier.padding(horizontal = 12.dp)) { Switch("오른쪽 스틱으로 부드럽게 스크롤", Prefs.stickScroll, "끄면 방향마다 동작을 지정할 수 있습니다") { Prefs.stickScroll = it } }
            Keys.stick.filter { !Prefs.stickScroll || it.code < Keys.RS_UP }.forEach { row(it) }
        } }
        item { Group("볼륨 키 · 키보드 · 리모컨") {
            Box(Modifier.padding(horizontal = 12.dp)) { Switch("볼륨 키 사용", Prefs.volumeKeys, "끄면 원래대로 소리를 조절합니다") { Prefs.volumeKeys = it } }
            Keys.board.forEach { row(it) }
        } }
        val extra = Keys.extra()
        if (extra.isNotEmpty()) item { Group("추가한 버튼") { extra.forEach { row(it) } } }
        item { Row(Modifier.fillMaxWidth(), Arrangement.End) { TextButton({ Prefs.keyMap = "" }) { Text("버튼을 모두 기본값으로") } } }
    }
    picked?.let { k ->
        Picker(k.name, Keys.act(k.code) ?: Act.NONE, false, { picked = null },
            if (Keys.known(k.code) || Keys.act(k.code) == null) null else ({ TextButton({ Keys.remove(k.code); picked = null }) { Text("이 버튼 빼기") } })) { Keys.set(k.code, it) }
    }
}
