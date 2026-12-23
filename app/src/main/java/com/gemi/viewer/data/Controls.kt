package com.gemi.viewer.data

import android.view.KeyEvent.*

/** 터치 영역과 버튼에 지정할 수 있는 동작. 이름은 설정에 저장되므로 바꾸지 않는다. */
enum class Act(val label: String, val group: String, /** 누르고 있으면 되풀이 */ val repeat: Boolean = false) {
    NONE("없음", "기본"), MENU("메뉴 열기", "기본"), CLOSE("책 닫기", "기본"),
    NEXT("다음 장", "이동", true), PREV("이전 장", "이동", true),
    DOWN("아래로 스크롤", "이동", true), UP("위로 스크롤", "이동", true),
    FWD5("5장 앞으로", "이동"), BACK5("5장 뒤로", "이동"), FWD10("10장 앞으로", "이동"), BACK10("10장 뒤로", "이동"),
    FIRST("첫 장", "이동"), LAST("마지막 장", "이동"), NEXT_BOOK("다음 책", "이동"), PREV_BOOK("이전 책", "이동"),
    RETURN("이동 전 쪽으로", "이동"), GOTO("쪽 번호로 이동", "이동"), GRID("쪽 목록", "이동"),
    ZOOM("확대 / 원래 크기", "보기"), ZOOM_IN("확대", "보기", true), ZOOM_OUT("축소", "보기", true), LENS("돋보기", "보기"),
    RTL("읽기 방향 전환", "보기"), MODE("페이지 / 웹툰 전환", "보기"), SPREAD("한 쪽 / 두 쪽 전환", "보기"), FIT("화면 / 너비 맞춤 전환", "보기"),
    ROTATE("화면 방향 전환", "보기"), TURN("이미지 90도 회전", "보기"), FLIP("이미지 좌우 반전", "보기"), CROP("여백 자르기 켜고 끄기", "보기"), GRAY("흑백 켜고 끄기", "보기"),
    BRIGHTER("밝게", "보기", true), DARKER("어둡게", "보기", true),
    BOOKMARK("북마크 추가", "기타"), SLIDESHOW("슬라이드쇼", "기타"), SHARE("현재 쪽 공유", "기타"), DELETE("책 삭제", "기타"),
    OPTIONS("보기 설정", "기타"), ZONES("터치 영역 보기", "기타");

    companion object { fun of(s: String?) = entries.find { it.name == s } }
}

class Zone(val l: Float, val t: Float, val r: Float, val b: Float) {
    operator fun contains(p: Pair<Float, Float>) = p.first >= l && p.first < r && p.second >= t && p.second < b
}

object Touch {
    const val TAP = 0
    const val LONG = 1
    const val DOUBLE = 2

    private fun rows(vararg y: Float, x: List<Float>) = y.toList().zipWithNext().flatMap { (t, b) -> x.zipWithNext().map { (l, r) -> Zone(l, t, r, b) } }
    private val thirds = listOf(0f, .3f, .7f, 1f)
    /** 1~5번은 퍼펙트 뷰어와 같은 모양. 겹치면 앞의 칸이 먼저다. */
    val layouts: List<List<Zone>> = listOf(
        rows(0f, .22f, x = thirds) + Zone(0f, .22f, .3f, .78f) + rows(.22f, .4f, .6f, .78f, x = listOf(.3f, .7f)) + Zone(.7f, .22f, 1f, .78f) + rows(.78f, 1f, x = thirds),
        listOf(Zone(0f, 0f, 1f, .22f)) + rows(.22f, .78f, x = thirds) + Zone(0f, .78f, 1f, 1f),
        rows(0f, 1f, x = thirds),
        listOf(Zone(.3f, .27f, .7f, .73f), Zone(0f, 0f, .5f, 1f), Zone(.5f, 0f, 1f, 1f)),
        listOf(Zone(.3f, .27f, .7f, .73f), Zone(0f, 0f, 1f, .5f), Zone(0f, .5f, 1f, 1f)),
        rows(0f, .25f, .75f, 1f, x = listOf(0f, 1f)),
        rows(0f, .33f, .67f, 1f, x = thirds),
    )
    private val taps: List<List<Act>> = with(Act.MENU) {
        listOf(
            listOf(Act.PREV_BOOK, this, Act.NEXT_BOOK, Act.PREV, this, this, this, Act.NEXT, Act.BACK10, Act.GRID, Act.FWD10),
            listOf(this, Act.PREV, this, Act.NEXT, Act.GRID),
            listOf(Act.PREV, this, Act.NEXT),
            listOf(this, Act.PREV, Act.NEXT),
            listOf(this, Act.PREV, Act.NEXT),
            listOf(Act.PREV, this, Act.NEXT),
            listOf(Act.PREV_BOOK, this, Act.NEXT_BOOK, Act.PREV, this, Act.NEXT, Act.BACK10, Act.GRID, Act.FWD10),
        )
    }

    /** x, y 는 0~1. 화면 밖으로 나가도 가장 가까운 칸을 준다. */
    fun hit(layout: Int, x: Float, y: Float): Int {
        val p = x.coerceIn(0f, .9999f) to y.coerceIn(0f, .9999f)
        return layouts[layout].indexOfFirst { p in it }
    }

    fun default(layout: Int, gesture: Int, cell: Int, doubleZoom: Boolean) = when (gesture) {
        TAP -> taps[layout][cell]; LONG -> Act.LENS; else -> if (doubleZoom) Act.ZOOM else Act.NONE
    }

    // 설정값
    fun layout(web: Boolean) = ((if (web) Prefs.layoutWeb else Prefs.layoutPage) - 1).coerceIn(layouts.indices)
    private fun key(web: Boolean, layout: Int, gesture: Int, cell: Int) = "${if (web) "w" else "p"}${layout + 1}.$gesture.$cell"
    fun act(web: Boolean, gesture: Int, cell: Int): Act = layout(web).let { l -> Act.of(Saved.parse(Prefs.touchMap)[key(web, l, gesture, cell)]) ?: default(l, gesture, cell, Prefs.doubleTapZoom) }
    fun acts(web: Boolean, gesture: Int) = layouts[layout(web)].indices.map { act(web, gesture, it) }
    fun set(web: Boolean, gesture: Int, cell: Int, a: Act) { Prefs.touchMap = Saved.put(Prefs.touchMap, key(web, layout(web), gesture, cell), a) }
    fun reset(web: Boolean, gesture: Int) { val k = key(web, layout(web), gesture, 0).dropLast(1); Prefs.touchMap = Saved.write(Saved.parse(Prefs.touchMap).filterKeys { !it.startsWith(k) }) }
}

/** "키=동작;키=동작". 기본값에서 바꾼 것만 저장한다. */
object Saved {
    fun parse(s: String): Map<String, String> = s.split(';').mapNotNull { e -> e.split('=').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
    fun write(m: Map<String, String>) = m.entries.joinToString(";") { "${it.key}=${it.value}" }
    fun put(s: String, k: String, a: Act) = write(parse(s) + (k to a.name))
}

object Keys {
    // 스틱은 키 코드가 없어 따로 번호를 붙인다
    const val LS_UP = 10001; const val LS_DOWN = 10002; const val LS_LEFT = 10003; const val LS_RIGHT = 10004
    const val RS_UP = 10005; const val RS_DOWN = 10006; const val RS_LEFT = 10007; const val RS_RIGHT = 10008

    class Key(val code: Int, val name: String, val act: Act)
    val pad = listOf(
        Key(KEYCODE_DPAD_LEFT, "방향키 ←", Act.PREV), Key(KEYCODE_DPAD_RIGHT, "방향키 →", Act.NEXT),
        Key(KEYCODE_DPAD_UP, "방향키 ↑", Act.UP), Key(KEYCODE_DPAD_DOWN, "방향키 ↓", Act.DOWN),
        Key(KEYCODE_BUTTON_A, "A (✕)", Act.NEXT), Key(KEYCODE_BUTTON_B, "B (○)", Act.CLOSE),
        Key(KEYCODE_BUTTON_X, "X (□)", Act.PREV), Key(KEYCODE_BUTTON_Y, "Y (△)", Act.MENU),
        Key(KEYCODE_BUTTON_L1, "L1 (LB)", Act.BACK10), Key(KEYCODE_BUTTON_R1, "R1 (RB)", Act.FWD10),
        Key(KEYCODE_BUTTON_L2, "L2 (LT)", Act.PREV_BOOK), Key(KEYCODE_BUTTON_R2, "R2 (RT)", Act.NEXT_BOOK),
        Key(KEYCODE_BUTTON_THUMBL, "왼쪽 스틱 누르기", Act.ZOOM), Key(KEYCODE_BUTTON_THUMBR, "오른쪽 스틱 누르기", Act.MODE),
        Key(KEYCODE_BUTTON_START, "START", Act.MENU), Key(KEYCODE_BUTTON_SELECT, "SELECT", Act.GRID),
    )
    val stick = listOf(
        Key(LS_LEFT, "왼쪽 스틱 ←", Act.PREV), Key(LS_RIGHT, "왼쪽 스틱 →", Act.NEXT), Key(LS_UP, "왼쪽 스틱 ↑", Act.UP), Key(LS_DOWN, "왼쪽 스틱 ↓", Act.DOWN),
        Key(RS_LEFT, "오른쪽 스틱 ←", Act.BACK5), Key(RS_RIGHT, "오른쪽 스틱 →", Act.FWD5), Key(RS_UP, "오른쪽 스틱 ↑", Act.ZOOM_IN), Key(RS_DOWN, "오른쪽 스틱 ↓", Act.ZOOM_OUT),
    )
    val board = listOf(
        Key(KEYCODE_VOLUME_UP, "볼륨 ↑", Act.PREV), Key(KEYCODE_VOLUME_DOWN, "볼륨 ↓", Act.NEXT),
        Key(KEYCODE_PAGE_UP, "Page Up", Act.PREV), Key(KEYCODE_PAGE_DOWN, "Page Down", Act.NEXT),
        Key(KEYCODE_SPACE, "스페이스", Act.NEXT), Key(KEYCODE_ENTER, "Enter", Act.MENU),
        Key(KEYCODE_MOVE_HOME, "Home", Act.FIRST), Key(KEYCODE_MOVE_END, "End", Act.LAST),
    )
    private val all = (pad + stick + board).associateBy { it.code }
    private val swap = listOf(KEYCODE_DPAD_LEFT to KEYCODE_DPAD_RIGHT, LS_LEFT to LS_RIGHT, RS_LEFT to RS_RIGHT).flatMap { (a, b) -> listOf(a to b, b to a) }.toMap()

    /** 키 코드가 없는(0) 버튼은 하드웨어 번호로 구분한다 */
    const val SCAN = 20000

    fun name(code: Int) = all[code]?.name ?: if (code > SCAN) "버튼 #${code - SCAN}" else keyCodeToString(code).removePrefix("KEYCODE_").replace('_', ' ')
    fun act(code: Int, saved: String = Prefs.keyMap): Act? = Act.of(Saved.parse(saved)["$code"]) ?: all[code]?.act
    /** 오른쪽에서 왼쪽으로 읽을 때는 기본 ← 와 → 를 바꾼다. 직접 연결한 키는 연결한 그대로 동작한다. */
    fun act(code: Int, mirrored: Boolean, saved: String = Prefs.keyMap): Act? =
        if (mirrored && code in swap && "$code" !in Saved.parse(saved)) all[swap[code]]?.act else act(code, saved)

    /** 이 기능에 연결된 키들. 한 기능에 여러 개를 걸 수 있다. */
    fun of(a: Act, saved: String = Prefs.keyMap): List<Int> = (all.keys + Saved.parse(saved).keys.mapNotNull { it.toIntOrNull() }).distinct().filter { act(it, saved) == a }
    /** 키 하나는 한 기능에만 연결된다. 다른 기능에 있던 키면 옮겨온다. */
    fun bind(code: Int, a: Act, saved: String = Prefs.keyMap) = Saved.put(saved, "$code", a)
    fun unbind(code: Int, saved: String = Prefs.keyMap) = if (code in all) Saved.put(saved, "$code", Act.NONE) else Saved.write(Saved.parse(saved) - "$code")
}

/**
 * 게임패드의 스틱과 트리거 값을 버튼처럼 바꾼다.
 * 트리거와 십자키는 기기에 따라 키와 축이 함께 오기도 해서, 이미 눌린 버튼은 다시 알리지 않는다.
 */
class Pad(private val emit: (code: Int, repeat: Boolean) -> Boolean) {
    private val held = HashSet<Int>()
    private val axes = HashSet<Int>()

    fun key(code: Int, down: Boolean, repeat: Boolean): Boolean = when {
        !down -> held.remove(code)
        repeat -> code in held && (emit(code, true) || true)
        code in held -> true
        else -> emit(code, false).also { if (it) held += code }
    }

    fun axis(v: Float, minus: Int?, plus: Int) { one(v, plus); minus?.let { one(-v, it) } }
    private fun one(v: Float, code: Int) {
        if (v > .6f && axes.add(code)) { if (code !in held && emit(code, false)) held += code }
        else if (v < .4f && axes.remove(code)) held -= code
    }
    /** 계속 기울이고 있는 스틱 */
    fun repeatAxes() { axes.filter { it in held }.forEach { emit(it, true) } }
    val tilted get() = axes.isNotEmpty()
    fun reset() { held.clear(); axes.clear() }
}
