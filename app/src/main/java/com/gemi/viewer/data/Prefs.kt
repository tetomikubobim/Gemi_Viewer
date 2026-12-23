package com.gemi.viewer.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** 바뀌면 화면이 바로 따라 바뀌는 설정값 */
object Prefs {
    private lateinit var sp: SharedPreferences
    fun init(c: Context) { sp = c.getSharedPreferences("prefs", 0) }
    private val all = ArrayList<P<*>>()

    /** 기기마다 달라야 하는 값. 백업으로 옮기면 두 기기가 같은 기기로 보인다. */
    private val own = setOf("syncId", "syncAt")
    fun dump() = org.json.JSONObject().apply { sp.all.forEach { (k, v) -> if (k !in own) put(k, v) } }
    fun restore(o: org.json.JSONObject) {
        // 잠금은 기기마다 직접 켠다
        val lock = appLock; val id = syncId
        sp.edit().clear().apply { o.keys().forEach { k -> when (val v = o.get(k)) { is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is String -> putString(k, v) } } }.commit()
        all.forEach { it.forget() }
        appLock = lock; syncId = id
    }

    private class P<T>(val default: T) : ReadWriteProperty<Any?, T> {
        private var loaded = false
        private var state by mutableStateOf(default)
        init { all += this }
        fun forget() { loaded = false; state = default }
        @Suppress("UNCHECKED_CAST")
        override fun getValue(thisRef: Any?, property: KProperty<*>): T {
            if (!loaded) { loaded = true; (sp.all[property.name] as? T)?.let { if (it != state) state = it } }
            return state
        }
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            loaded = true; state = value
            sp.edit().apply { when (value) { is Boolean -> putBoolean(property.name, value); is Int -> putInt(property.name, value); is String -> putString(property.name, value) } }.apply()
        }
    }

    /** 지금 보고 있는 책의 보기 방식 */
    class Look(val uri: String, saved: Map<String, String>) { val values = androidx.compose.runtime.mutableStateMapOf<String, String>().apply { putAll(saved) } }
    var look by mutableStateOf<Look?>(null)
    fun resetLook() { look?.let { it.values.clear(); Db.setLook(it.uri, "") } }

    /** 책을 보는 동안에는 그 책에만 적용되는 설정. session 이면 책마다 기억하기를 꺼도 지금 책에만 적용한다. */
    private class B<T>(private val p: P<T>, private val session: Boolean = false) : ReadWriteProperty<Any?, T> {
        @Suppress("UNCHECKED_CAST")
        override fun getValue(thisRef: Any?, property: KProperty<*>): T {
            val v = look?.takeIf { session || perBook }?.values?.get(property.name) ?: return if (session) p.default else p.getValue(thisRef, property)
            return when (p.default) { is Boolean -> v == "true"; is Int -> v.toIntOrNull() ?: p.default; else -> v } as T
        }
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            val l = look
            if (l != null && (session || perBook)) { l.values[property.name] = "$value"; if (perBook) Db.setLook(l.uri, Saved.write(l.values.toMap())) }
            else if (!session) p.setValue(thisRef, property, value)
        }
    }

    // 탐색기, 책장
    var sort by P("name")          // name, date, size
    var sortDesc by P(false)
    var shelfByAuthor by P(false)  // 책장에서만 쓰는 작가순. 켜져 있으면 sort 대신 쓴다
    var authorSort by P("name")    // 작가 탭: name, count
    var authorDesc by P(false)
    var shelfView by P(3)          // 0 목록, 2~4 열, -1 움짤 재생
    var filesView by P(0)
    var foldersFirst by P(true)
    var showHidden by P(false)
    var showExt by P(true)
    var showCount by P(true)
    var woodShelf by P(false)
    var netCovers by P(true)
    var newDays by P(14)
    var startScreen by P("shelf")  // shelf, files, authors, last
    var theme by P("system")       // system, light, dark
    var lastFolder by P("/storage/emulated/0")
    // 뷰어
    var perBook by P(true)         // B 로 만든 설정을 책마다 따로 기억
    var mode by B(P("page"))       // page, webtoon
    var rtl by B(P(false))
    var spread by B(P("auto"))     // off, auto(가로일 때), on
    var coverAlone by B(P(true))
    var fit by B(P("screen"))      // screen, width
    var crop by B(P(false))
    var turn by B(P(0), true)      // 이미지를 시계 방향으로 90도씩 몇 번
    var flip by B(P(false), true)
    var sharp by P(0)              // 0~3
    var filter by P("none")        // none, gray, invert, sepia
    var background by P("black")   // black, gray, white
    var gap by P(0)
    var animatePage by P(true)
    var tapZones by P(true)
    var doubleTapZoom by P(false)
    var edgeBrightness by P(true)
    var volumeKeys by P(true)
    var keepOn by P(true)
    var showInfo by P(true)
    var autoNext by P(true)
    var alwaysFirst by P(false)
    var prevAtEnd by P(false)      // 이전 책으로 넘어가면 마지막 쪽부터
    var orientation by P("auto")   // auto, portrait, landscape
    var brightness by P(-1)        // -1 이면 시스템 밝기
    var slideSeconds by P(5)
    var scrollPart by P(80)        // 한 번에 스크롤할 화면 비율
    var showClock by P(false)
    var blueLight by P(0)          // 0~100
    var contrast by P(0)           // -50~50
    var light by P(0)              // -50~50
    var lensZoom by P(200)
    // 조작: 바꾼 것만 저장
    var layoutPage by P(1)
    var layoutWeb by P(6)
    var touchMap by P("")
    var keyMap by P("")
    var mirrorZones by P(true)
    var stickScroll by P(true)
    var zonesSeen by P(false)
    // 동기화
    var syncFolder by P("")
    var syncId by P("")
    var syncAt by P("")
    // 앱
    var appLock by P(false)
    var autoUpdate by P(true)
    // 텍스트
    var textSize by P(18)
    var textLine by P(16)
    var textTheme by P("dark")     // dark, light, sepia
}
