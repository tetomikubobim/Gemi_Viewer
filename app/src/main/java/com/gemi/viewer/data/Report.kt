package com.gemi.viewer.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** 오류 로그. 폰 안에만 저장하고, 사용자가 누를 때만 깃헙 이슈 화면으로 넘긴다. */
object Report {
    /** 첫 줄은 어디서 났는지, 둘째 줄은 앱과 기기 정보 */
    class Entry(val file: File, val time: Long, val crash: Boolean, val text: String) {
        val title get() = text.lineSequence().first()
        val cause get() = text.lineSequence().drop(3).firstOrNull().orEmpty()
    }

    private const val KEEP = 30
    private lateinit var dir: File
    private lateinit var sp: SharedPreferences
    private lateinit var device: String
    private val worker = Executors.newSingleThreadExecutor()
    private val reported = HashSet<String>()
    /** 가려야 할 서버 정보. 아직 못 읽었으면 null 이고, 그동안은 오류 문구를 아예 남기지 않는다. */
    @Volatile private var servers: List<String>? = null
    @Volatile var screen = "시작"
    /** 지금 보고 있는 파일의 경로 조각. 앱이 죽을 때 문구에서 가린다. */
    @Volatile var names: List<String> = emptyList()
    var unseen by mutableStateOf(false); private set
    var revision by mutableIntStateOf(0); private set

    fun init(c: Context) {
        dir = File(c.filesDir, "report").apply { mkdirs() }
        sp = c.getSharedPreferences("report", 0)
        val p = c.packageManager.getPackageInfo(c.packageName, 0)
        device = "앱 ${p.versionName} (${p.longVersionCode}) · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MODEL}"
        unseen = crashedSince(sp.getLong("seen", 0))
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { write(true, System.currentTimeMillis(), "앱 종료 · $screen", "스레드 ${t.name.takeWhile { it != ' ' && it != '/' }}, ${memory()}", Redact.trace(e) { clean(it, names) }) } catch (_: Throwable) {}
            next?.uncaughtException(t, e)
        }
        refreshServers()
        if (Build.VERSION.SDK_INT >= 30) worker.execute { runCatching { exits(c) } }
    }

    fun refreshServers() = worker.execute {
        runCatching { servers = Db.servers().flatMap { listOf(it.host, it.user, it.password, it.domain, it.name) + Redact.parts(it.path) } + Update.token }
    }

    private fun clean(s: String, names: Collection<String> = emptyList(), extra: Collection<String> = emptyList()) =
        servers?.let { Redact.text(s, names, it + extra) } ?: "(내용 생략)"

    private fun memory() = Runtime.getRuntime().let { "메모리 ${(it.totalMemory() - it.freeMemory()) shr 20}/${it.maxMemory() shr 20}MB" }

    /** 앱이 죽지는 않은 오류. 같은 오류는 한 번 실행하는 동안 한 번만 남긴다. */
    fun error(where: String, e: Throwable, names: Collection<String> = emptyList(), secrets: Collection<String> = emptyList()) {
        if (e is kotlinx.coroutines.CancellationException) return
        // 사용자가 바로 알 수 있는 안내는 오류가 아니다
        if (e.message?.let { "이름입니다" in it || it == "취소했습니다" || it.startsWith("암호가 걸린") } == true) return
        val time = System.currentTimeMillis(); val mem = memory(); val at = screen
        worker.execute {
            runCatching {
                val t = Redact.trace(e) { clean(it, names, secrets) }
                if (reported.add(where + t)) write(false, time, where, "화면 $at, $mem", t)
            }
        }
    }

    @Synchronized private fun write(crash: Boolean, time: Long, title: String, info: String, body: String) {
        val at = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(time))
        File(dir, "${time}_${if (crash) "crash" else "error"}.txt").writeText("$title\n$device\n$at, $info\n$body")
        files().drop(KEEP).forEach { it.delete() }
        revision++
    }

    /** 자바 예외로 잡히지 않는 종료: 멈춤, 네이티브 오류, 보고 있던 중의 메모리 부족 */
    @androidx.annotation.RequiresApi(30)
    private fun exits(c: Context) {
        val last = sp.getLong("exit", 0)
        val all = c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(c.packageName, 0, 16)
        sp.edit().putLong("exit", maxOf(last, all.maxOfOrNull { it.timestamp } ?: 0, 1)).apply()
        if (last == 0L) return
        for (x in all.filter { it.timestamp > last }) {
            val what = when (x.reason) {
                ApplicationExitInfo.REASON_ANR -> "응답 없음"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "네이티브 오류"
                ApplicationExitInfo.REASON_LOW_MEMORY -> if (x.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) "메모리 부족" else continue
                else -> continue
            }
            val main = if (x.reason != ApplicationExitInfo.REASON_ANR) "" else runCatching {
                x.traceInputStream?.bufferedReader()?.useLines { l -> l.dropWhile { !it.startsWith("\"main\"") }.takeWhile { it.isNotBlank() }.filter { "at " in it }.take(60).joinToString("\n") { it.trim() } }
            }.getOrNull().orEmpty()
            write(true, x.timestamp, "앱 종료 · $what", "메모리 ${x.pss shr 10}MB", (clean(x.description ?: what) + "\n" + main).trim())
            unseen = true
        }
    }

    private fun files() = dir.listFiles().orEmpty().filter { it.name.endsWith(".txt") }.sortedByDescending { it.name }
    private fun File.time() = name.substringBefore('_').toLongOrNull() ?: 0
    private fun File.crash() = name.endsWith("_crash.txt")
    private fun crashedSince(t: Long) = files().any { it.crash() && it.time() > t }

    fun count() = files().size
    @Synchronized fun list() = files().mapNotNull { f -> runCatching { Entry(f, f.time(), f.crash(), f.readText()) }.getOrNull() }
    fun seen() { unseen = false; sp.edit().putLong("seen", System.currentTimeMillis()).apply() }
    @Synchronized fun delete(list: List<Entry>) { list.forEach { it.file.delete() }; revision++ }
}
