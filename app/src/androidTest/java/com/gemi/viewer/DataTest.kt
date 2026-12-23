package com.gemi.viewer

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gemi.viewer.data.*
import com.gemi.viewer.storage.Item
import com.gemi.viewer.storage.Server
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

/** 사용자의 진짜 데이터를 건드리지 않도록 이름이 다른 저장소에서 돌린다. */
@RunWith(AndroidJUnit4::class)
class DataTest {
    private val real: Context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private class Side(c: Context) : ContextWrapper(c) {
        override fun getSharedPreferences(n: String, m: Int) = super.getSharedPreferences("test_$n", m)!!
        override fun getDatabasePath(n: String): File = super.getDatabasePath("test_" + File(n).name)
        override fun getApplicationContext(): Context = this
    }
    private val side = Side(real)

    @Before fun swap() { assertTrue(side.getDatabasePath("gemi.db").name == "test_gemi.db"); Db.init(side); Prefs.init(side); Prefs.restore(org.json.JSONObject()) }
    @After fun back() {
        Db.init(real); Prefs.restore(org.json.JSONObject()); Prefs.init(real)
        real.deleteDatabase("test_gemi.db"); real.deleteSharedPreferences("test_prefs")
    }

    @Test fun backupRoundTrip() {
        val id = Db.save(Server(0, "smb", "집", "nas.local", 445, user = "me", password = "s3cret"))
        val book = Item("smb://$id/책/[홍] 바다 'x'.zip", "[홍] 바다 'x'.zip", false, 1234567890123, 99)
        Db.addShelf("smb://$id/책"); Db.saveProgress(book, 7, 30); Db.addBookmark(book, 3); Db.setAuthor(book.uri, "홍")
        Prefs.rtl = true; Prefs.scrollPart = 55; Prefs.appLock = true; Touch.set(false, Touch.TAP, 0, Act.FWD5); Prefs.keyMap = Keys.bind(131, Act.NEXT_BOOK)
        val text = Backup.export()
        assertFalse("비밀번호가 백업에 들어감", "s3cret" in text)

        Db.deleteServer(Db.servers().single()); Db.save(Server(0, "smb", "다른 이름", "nas.local", user = "me", password = "s3cret")); Db.addShelf("/x"); Prefs.restore(org.json.JSONObject().put("rtl", false))
        Prefs.appLock = false
        Backup.import(text)
        assertEquals(listOf("smb://$id/책"), Db.shelf())
        assertEquals(book to 7, Db.history().single().let { it.item to it.page }); assertEquals(3, Db.bookmarks().single().page); assertEquals("홍", Db.authorOverrides()[book.uri])
        Db.servers().single().let { assertEquals("집", it.name); assertEquals("같은 서버의 비밀번호는 살아 있어야", "s3cret", it.password) }
        assertTrue(Prefs.rtl); assertEquals(55, Prefs.scrollPart); assertFalse("잠금은 옮기지 않는다", Prefs.appLock)
        assertEquals(Act.FWD5, Touch.act(false, Touch.TAP, 0)); assertEquals(Act.NEXT_BOOK, Keys.act(131))
        // 오른쪽에서 왼쪽으로 읽으면 좌우 버튼이 바뀐다
        assertEquals(Act.PREV, Keys.act(android.view.KeyEvent.KEYCODE_DPAD_RIGHT, true)); assertEquals(Act.NEXT, Keys.act(Keys.LS_LEFT, true))
        Touch.reset(false, Touch.TAP); assertEquals(Act.PREV_BOOK, Touch.act(false, Touch.TAP, 0))
    }

    @Test fun positionsFromAnotherDevice() {
        val a = Item("dav://1/가/a.zip", "a.zip", false, 10); val b = Item("/sdcard/b.zip", "b.zip", false, 20)
        Db.saveProgress(a, 2, 30); val t = Db.progress(a.uri)!!.opened
        assertFalse(Db.receive(emptyList()))
        assertTrue(Db.receive(listOf(Mark(Sync.key(a), 9, 30, t + 5), Mark(Sync.key(b), 4, 8, t + 1))))
        assertEquals("나중에 읽은 쪽이 이긴다", 9, Db.progress(a.uri)!!.page)
        assertEquals("연 적 없는 책도 이어 본다", 4, Db.progressOf(b)!!.page); assertNull(Db.progress(b.uri))
        assertEquals(4, com.gemi.viewer.ui.progressFor(listOf(b))[b.uri]!!.page)
        assertFalse("같은 것을 다시 받으면 바뀌는 게 없다", Db.receive(listOf(Mark(Sync.key(a), 9, 30, t + 5), Mark(Sync.key(a), 1, 30, t - 5))))
        assertEquals(9, Db.progress(a.uri)!!.page)
        Thread.sleep(20); Db.clearHistory()
        assertNull("지운 기록이 되살아나면 안 된다", Db.progressOf(a)); assertNull(Db.progressOf(b)); Db.receive(listOf(Mark(Sync.key(a), 9, 30, t + 5))); assertNull(Db.progressOf(a))
        assertTrue(Db.receive(listOf(Mark(Sync.key(a), 12, 30, System.currentTimeMillis() + 1000)))); assertEquals("그 뒤에 읽은 것은 받는다", 12, Db.progressOf(a)!!.page)
    }

    @Test fun lookPerBook() {
        Prefs.mode = "page"; Prefs.rtl = false; Prefs.perBook = true
        Prefs.look = Prefs.Look("/a", emptyMap()); Prefs.mode = "webtoon"; Prefs.turn = 1
        assertEquals("webtoon", Prefs.mode); assertFalse(Prefs.rtl); assertEquals(mapOf("mode" to "webtoon", "turn" to "1"), Saved.parse(Db.look("/a")))
        Prefs.look = null; assertEquals("다른 책은 그대로", "page", Prefs.mode); assertEquals(0, Prefs.turn)
        Prefs.look = Prefs.Look("/a", Saved.parse(Db.look("/a"))); assertEquals("webtoon", Prefs.mode)
        Prefs.perBook = false; assertEquals("page", Prefs.mode); Prefs.rtl = true; Prefs.turn = 3; Prefs.look = null
        assertTrue("끄면 전체 설정이 바뀐다", Prefs.rtl); assertEquals("회전은 전체에 남지 않는다", 0, Prefs.turn); assertEquals("1", Saved.parse(Db.look("/a"))["turn"])
        Prefs.perBook = true; Prefs.look = Prefs.Look("/a", Saved.parse(Db.look("/a"))); Prefs.resetLook(); assertEquals("page", Prefs.mode); assertEquals("", Db.look("/a")); Prefs.look = null
    }

    @Test fun oldBackupStillLoads() {
        Db.setFav("Kim", true); Db.setLook("/a", "rtl=true"); Prefs.syncId = "phone001"
        val now = Backup.export(); assertFalse("기기 번호는 옮기지 않는다", "phone001" in now)
        Db.setFav("Kim", false); Prefs.syncId = "tablet01"; Backup.import(now)
        assertEquals(setOf("kim"), Db.favs()); assertEquals("rtl=true", Db.look("/a")); assertEquals("tablet01", Prefs.syncId)
        val old = org.json.JSONObject(now).apply { getJSONObject("tables").run { remove("fav"); remove("look") } }.toString()
        Backup.import(old); assertEquals(emptySet<String>(), Db.favs())
    }

    @Test fun wrongFileChangesNothing() {
        Db.addShelf("/keep")
        for (bad in listOf("", "그냥 글", "{}", "{\"gemi\":1}", "{\"gemi\":1,\"tables\":{}}", "{\"gemi\":1,\"prefs\":{},\"tables\":{\"shelf\":[]}}")) assertThrows(Exception::class.java) { Backup.import(bad) }
        assertEquals(listOf("/keep"), Db.shelf())
    }

    @Test fun readsReleaseJson() {
        val r = Update.parse("""{"tag_name":"v1.2.3","body":null,"assets":[{"name":"m.zip","url":"z","size":1},{"name":"a.apk","url":"u","size":5,"digest":null}]}""")!!
        assertEquals("1.2.3", r.version); assertEquals("", r.notes); assertEquals("u", r.url); assertNull(r.sha256)
        assertNull(Update.parse("""{"tag_name":"v1","assets":[]}"""))
    }
}
