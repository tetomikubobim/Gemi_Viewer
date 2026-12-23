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
        Prefs.rtl = true; Prefs.scrollPart = 55; Prefs.appLock = true; Touch.set(false, Touch.TAP, 0, Act.FWD5); Keys.set(131, Act.NEXT_BOOK)
        val text = Backup.export()
        assertFalse("비밀번호가 백업에 들어감", "s3cret" in text)

        Db.deleteServer(Db.servers().single()); Db.save(Server(0, "smb", "다른 이름", "nas.local", user = "me", password = "s3cret")); Db.addShelf("/x"); Prefs.restore(org.json.JSONObject().put("rtl", false))
        Prefs.appLock = false
        Backup.import(text)
        assertEquals(listOf("smb://$id/책"), Db.shelf())
        assertEquals(book to 7, Db.history().single().let { it.item to it.page }); assertEquals(3, Db.bookmarks().single().page); assertEquals("홍", Db.authorOverrides()[book.uri])
        Db.servers().single().let { assertEquals("집", it.name); assertEquals("같은 서버의 비밀번호는 살아 있어야", "s3cret", it.password) }
        assertTrue(Prefs.rtl); assertEquals(55, Prefs.scrollPart); assertFalse("잠금은 옮기지 않는다", Prefs.appLock)
        assertEquals(Act.FWD5, Touch.act(false, Touch.TAP, 0)); assertEquals(Act.NEXT_BOOK, Keys.act(131)); assertEquals(listOf(131), Keys.extra().map { it.code })
        // 오른쪽에서 왼쪽으로 읽으면 좌우 버튼이 바뀐다
        assertEquals(Act.PREV, Keys.act(android.view.KeyEvent.KEYCODE_DPAD_RIGHT, true)); assertEquals(Act.NEXT, Keys.act(Keys.LS_LEFT, true))
        Touch.reset(false, Touch.TAP); assertEquals(Act.PREV_BOOK, Touch.act(false, Touch.TAP, 0))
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
