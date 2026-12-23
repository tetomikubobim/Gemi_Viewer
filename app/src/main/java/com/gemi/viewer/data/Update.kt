package com.gemi.viewer.data

import android.app.*
import android.app.job.*
import android.content.*
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gemi.viewer.MainActivity
import com.gemi.viewer.R
import com.gemi.viewer.storage.StorageException
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 깃헙 릴리스에서 새 버전을 찾아 받고 설치한다. 저장소가 비공개면 읽기 전용 토큰이 필요하다. */
object Update {
    class Release(val version: String, val notes: String, val url: String, val size: Long, val sha256: String?)
    sealed interface State { data object Idle : State; class Downloading(val part: Float) : State; data object Installing : State; class Failed(val why: String) : State }

    private lateinit var sp: SharedPreferences
    private lateinit var api: String
    lateinit var current: String private set
    /** 지금 버전보다 새 릴리스 */
    var latest by mutableStateOf<Release?>(null); private set
    /** 새 버전 안내 창을 띄울지 */
    var show by mutableStateOf(false)
    var state by mutableStateOf<State>(State.Idle)
    /** 한 번이라도 확인에 성공했으면 그때부터 알림 권한을 물어볼 만하다 */
    var reachable by mutableStateOf(false); private set
    @Volatile var cancelled = false

    private val http by lazy { OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build() }

    fun init(c: Context) {
        sp = c.getSharedPreferences("update", 0)
        api = c.getString(R.string.update_api)
        current = c.packageManager.getPackageInfo(c.packageName, 0).versionName.orEmpty()
        reachable = sp.getBoolean("reachable", false)
    }

    var token: String
        get() = Secret.open(sp.getString("token", "")!!)
        set(v) { sp.edit().putString("token", Secret.seal(v.trim())).putLong("checked", 0).apply() }
    val hasToken get() = sp.getString("token", "") != ""
    var asked: Boolean get() = sp.getBoolean("asked", false); set(v) = sp.edit().putBoolean("asked", v).apply()

    private fun request(url: String, accept: String) = Request.Builder().url(url).header("Accept", accept).header("User-Agent", "GemiViewer")
        // 토큰은 깃헙 API 에만 보낸다. 실제 파일이 있는 다른 서버로 넘어갈 때는 OkHttp 가 뗀다.
        .apply { if (url.substringBefore("/repos/") == api.substringBefore("/repos/")) token.takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") } }.build()

    fun parse(json: String): Release? {
        val o = JSONObject(json)
        val a = o.getJSONArray("assets")
        val apk = (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
        return Release(o.getString("tag_name").removePrefix("v"), (if (o.isNull("body")) "" else o.optString("body")).replace("\r", ""), apk.getString("url"), apk.getLong("size"),
            apk.optString("digest").takeIf { it.startsWith("sha256:") }?.substringAfter(':'))
    }

    /** 새 버전이 있으면 돌려준다 */
    fun check(): Release? {
        http.newCall(request(api, "application/vnd.github+json")).execute().use { r ->
            if (!r.isSuccessful) throw StorageException(when (r.code) {
                401 -> "깃헙 토큰이 잘못됐거나 만료됐습니다"
                404 -> if (hasToken) "토큰으로 저장소를 볼 수 없습니다. 권한을 확인하세요" else "저장소가 비공개라 깃헙 토큰이 필요합니다"
                403, 429 -> "깃헙 요청 한도를 넘었습니다. 잠시 뒤 다시 시도하세요"
                else -> "깃헙 오류 ${r.code}"
            })
            val found = parse(r.body!!.string())?.takeIf { newer(it.version, current) }
            sp.edit().putLong("checked", System.currentTimeMillis()).putBoolean("reachable", true).apply()
            reachable = true; latest = found
            return found
        }
    }

    /** 앱을 켰을 때. 6시간 안에 확인했으면 건너뛴다. 실패는 알리지 않는다. */
    fun checkQuietly() {
        if (!Prefs.autoUpdate || System.currentTimeMillis() - sp.getLong("checked", 0) < 6 * 3600_000L) return
        runCatching { check() }.getOrNull()?.let { if (it.version != sp.getString("skip", "")) show = true }
    }
    fun later() { show = false; sp.edit().putString("skip", latest?.version).apply() }

    fun newer(a: String, b: String): Boolean {
        fun n(s: String) = s.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val x = n(a); val y = n(b)
        for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
        return false
    }

    /** 받아서 확인한 뒤 시스템 설치 화면을 띄운다 */
    fun run(c: Context, r: Release) {
        cancelled = false; state = State.Downloading(0f)
        val f = File(File(c.cacheDir, "update").apply { deleteRecursively(); mkdirs() }, "update.apk")
        val sum = MessageDigest.getInstance("SHA-256")
        http.newCall(request(r.url, "application/octet-stream")).execute().use { s ->
            if (!s.isSuccessful) throw StorageException("새 버전을 받지 못했습니다 (${s.code})")
            s.body!!.byteStream().use { i -> f.outputStream().use { o ->
                val b = ByteArray(1 shl 16); var done = 0L; var shown = 0
                while (true) {
                    if (cancelled) throw StorageException("취소했습니다")
                    val n = i.read(b); if (n < 0) break
                    o.write(b, 0, n); sum.update(b, 0, n); done += n
                    val p = (done * 100 / r.size.coerceAtLeast(1)).toInt(); if (p != shown) { shown = p; state = State.Downloading((p / 100f).coerceAtMost(1f)) }
                }
            } }
        }
        if (f.length() != r.size || (r.sha256 != null && sum.digest().joinToString("") { "%02x".format(it) } != r.sha256)) { f.delete(); throw StorageException("받은 파일이 손상됐습니다. 다시 시도하세요") }
        val p = c.packageManager.getPackageArchiveInfo(f.path, 0) ?: throw StorageException("설치 파일을 읽을 수 없습니다")
        if (p.packageName != c.packageName) throw StorageException("다른 앱의 설치 파일입니다")
        if (p.longVersionCode <= c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode) throw StorageException("이미 설치된 버전입니다")
        state = State.Installing
        val installer = c.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(c.packageName); setSize(f.length()) })
        installer.openSession(id).use { s ->
            s.openWrite("apk", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            s.commit(PendingIntent.getBroadcast(c, id, Intent(c, InstallReceiver::class.java), flags).intentSender)
        }
    }

    // ---- 백그라운드 확인과 알림 ----

    fun schedule(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java)
        if (!Prefs.autoUpdate) return js.cancel(JOB)
        if (js.getPendingJob(JOB) == null) js.schedule(JobInfo.Builder(JOB, ComponentName(c, UpdateJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(24 * 3600_000L).setPersisted(true).build())
    }

    fun notify(c: Context, r: Release) {
        if (sp.getString("notified", "") == r.version || r.version == sp.getString("skip", "")) return
        val nm = c.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        nm.createNotificationChannel(NotificationChannel("update", "새 버전 알림", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, 1, Intent(c, MainActivity::class.java).putExtra("update", true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(1, Notification.Builder(c, "update").setSmallIcon(R.drawable.ic_update).setContentTitle("Gemi Viewer ${r.version}").setContentText("새 버전이 나왔습니다. 눌러서 업데이트하세요.").setContentIntent(open).setAutoCancel(true).build())
        sp.edit().putString("notified", r.version).apply()
    }
    private const val JOB = 1
}

class UpdateJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        Thread { runCatching { Update.check()?.let { Update.notify(this, it) } }; jobFinished(p, false) }.start()
        return true
    }
    override fun onStopJob(p: JobParameters) = false
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Update.state = Update.State.Idle
            PackageInstaller.STATUS_FAILURE_ABORTED -> Update.state = Update.State.Failed("설치를 취소했습니다")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> Update.state = Update.State.Failed("서명이 다르거나 이 기기에 맞지 않는 파일입니다")
            PackageInstaller.STATUS_FAILURE_STORAGE -> Update.state = Update.State.Failed("저장 공간이 부족합니다")
            else -> Update.state = Update.State.Failed("설치하지 못했습니다")
        }
    }
}
