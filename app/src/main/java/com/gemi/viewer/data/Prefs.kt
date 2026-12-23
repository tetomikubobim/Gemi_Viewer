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

    fun dump() = org.json.JSONObject().apply { sp.all.forEach { (k, v) -> put(k, v) } }
    fun restore(o: org.json.JSONObject) {
        // 잠금은 기기마다 직접 켠다
        val lock = appLock
        sp.edit().clear().apply { o.keys().forEach { k -> when (val v = o.get(k)) { is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is String -> putString(k, v) } } }.commit()
        all.forEach { it.forget() }
        appLock = lock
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

    // 탐색기, 책장
    var sort by P("name")          // name, date, size
    var sortDesc by P(false)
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
    var mode by P("page")          // page, webtoon
    var rtl by P(false)
    var spread by P("auto")        // off, auto(가로일 때), on
    var coverAlone by P(true)
    var fit by P("screen")         // screen, width
    var crop by P(false)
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
    // 앱
    var appLock by P(false)
    var autoUpdate by P(true)
    // 텍스트
    var textSize by P(18)
    var textLine by P(16)
    var textTheme by P("dark")     // dark, light, sepia
}
