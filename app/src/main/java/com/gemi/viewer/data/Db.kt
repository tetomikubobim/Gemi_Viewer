package com.gemi.viewer.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.gemi.viewer.storage.Item
import com.gemi.viewer.storage.Server
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Progress(val item: Item, val page: Int, val pages: Int, val opened: Long)
data class Bookmark(val id: Long, val item: Item, val page: Int, val created: Long)

object Db {
    private lateinit var h: SQLiteOpenHelper
    private val BY_URI = listOf("shelf", "progress", "bookmark", "author", "book", "look")
    private val w: SQLiteDatabase get() = h.writableDatabase

    fun init(c: Context) {
        h = object : SQLiteOpenHelper(c, "gemi.db", null, 1) {
            override fun onCreate(d: SQLiteDatabase) {
                d.execSQL("CREATE TABLE server(id INTEGER PRIMARY KEY AUTOINCREMENT,type TEXT,name TEXT,host TEXT,port INT,path TEXT,https INT,domain TEXT,user TEXT,password TEXT)")
                d.execSQL("CREATE TABLE shelf(uri TEXT PRIMARY KEY)")
                d.execSQL("CREATE TABLE progress(uri TEXT PRIMARY KEY,name TEXT,dir INT,size INT,time INT,page INT,pages INT,opened INT)")
                d.execSQL("CREATE TABLE bookmark(id INTEGER PRIMARY KEY AUTOINCREMENT,uri TEXT,name TEXT,dir INT,size INT,time INT,page INT,created INT,UNIQUE(uri,page))")
                d.execSQL("CREATE TABLE author(uri TEXT PRIMARY KEY,name TEXT)")
                d.execSQL("CREATE TABLE book(uri TEXT PRIMARY KEY,name TEXT,dir INT,size INT,time INT,root TEXT)")
            }
            // 표를 더하기만 하므로 버전은 그대로 둔다. 예전 앱으로 되돌려도 열린다.
            override fun onOpen(d: SQLiteDatabase) {
                d.execSQL("CREATE TABLE IF NOT EXISTS fav(key TEXT PRIMARY KEY,name TEXT)")
                d.execSQL("CREATE TABLE IF NOT EXISTS look(uri TEXT PRIMARY KEY,data TEXT)")
                d.execSQL("CREATE TABLE IF NOT EXISTS remote(key TEXT PRIMARY KEY,page INT,pages INT,opened INT)")
                d.execSQL("CREATE TABLE IF NOT EXISTS gone(key TEXT PRIMARY KEY,opened INT)")
            }
            override fun onUpgrade(d: SQLiteDatabase, a: Int, b: Int) {}
        }
    }

    private fun <T> query(sql: String, vararg a: String, map: (Cursor) -> T): List<T> =
        w.rawQuery(sql, a).use { c -> buildList { while (c.moveToNext()) add(map(c)) } }
    private fun Cursor.s(n: String) = getString(getColumnIndexOrThrow(n)) ?: ""
    private fun Cursor.l(n: String) = getLong(getColumnIndexOrThrow(n))
    private fun Cursor.item() = Item(s("uri"), s("name"), l("dir") == 1L, l("size"), l("time"))
    private fun Item.values() = ContentValues().apply { put("uri", uri); put("name", name); put("dir", isDir); put("size", size); put("time", time) }
    private fun put(table: String, v: ContentValues) = w.insertWithOnConflict(table, null, v, SQLiteDatabase.CONFLICT_REPLACE)

    // 서버
    private fun Cursor.server() = Server(l("id"), s("type"), s("name"), s("host"), l("port").toInt(), s("path"), l("https") == 1L, s("domain"), s("user"), Secret.open(s("password")))
    fun servers() = query("SELECT * FROM server ORDER BY name") { it.server() }
    fun server(id: Long) = query("SELECT * FROM server WHERE id=?", "$id") { it.server() }.firstOrNull()
    fun save(s: Server): Long = put("server", ContentValues().apply {
        if (s.id > 0) put("id", s.id)
        put("type", s.type); put("name", s.name); put("host", s.host); put("port", s.port); put("path", s.path)
        put("https", s.https); put("domain", s.domain); put("user", s.user); put("password", Secret.seal(s.password))
    })
    fun deleteServer(s: Server) = tx {
        w.delete("server", "id=?", arrayOf("${s.id}"))
        for (t in BY_URI) w.delete(t, "uri=? OR substr(uri,1,?)=?", arrayOf(s.uri, "${s.uri.length + 1}", s.uri + "/"))
    }

    // 책장 폴더
    fun shelf() = query("SELECT uri FROM shelf ORDER BY rowid") { it.getString(0) }
    fun addShelf(uri: String) { put("shelf", ContentValues().apply { put("uri", uri) }) }
    fun removeShelf(uri: String) = tx { w.delete("shelf", "uri=?", arrayOf(uri)); w.delete("book", "root=?", arrayOf(uri)) }

    // 읽은 위치
    fun progress(uri: String) = query("SELECT * FROM progress WHERE uri=?", uri) { it.prog() }.firstOrNull()
    fun history(limit: Int = 300) = query("SELECT * FROM progress ORDER BY opened DESC LIMIT $limit") { it.prog() }
    private fun Cursor.prog() = Progress(item(), l("page").toInt(), l("pages").toInt(), l("opened"))
    fun saveProgress(i: Item, page: Int, pages: Int) { Sync.dirty = true; put("progress", i.values().apply { put("page", page); put("pages", pages); put("opened", System.currentTimeMillis()) }) }
    // 이 기기에서 지운 기록이 다른 기기의 것으로 되살아나지 않게 지운 때를 적어 둔다
    private fun bury(key: String) { put("gone", ContentValues().apply { put("key", key); put("opened", System.currentTimeMillis()) }) }
    fun forgetProgress(i: Item) = tx { bury(Sync.key(i)); w.delete("progress", "uri=?", arrayOf(i.uri)) }
    fun clearHistory() = tx { (query("SELECT * FROM progress") { Sync.key(it.item()) } + query("SELECT key FROM remote") { it.getString(0) }).forEach(::bury); w.delete("progress", null, null) }

    // 다른 기기에서 읽은 위치
    private fun Cursor.mark() = Mark(s("key"), l("page").toInt(), l("pages").toInt(), l("opened"))
    private const val ALIVE = "SELECT r.* FROM remote r LEFT JOIN gone g ON g.key=r.key WHERE (g.opened IS NULL OR g.opened<r.opened)"
    fun mark(i: Item) = query("$ALIVE AND r.key=?", Sync.key(i)) { it.mark() }.firstOrNull()
    fun remote() = query(ALIVE) { it.mark() }.associateBy { it.key }
    fun marks(limit: Int) = query("SELECT * FROM progress ORDER BY opened DESC LIMIT $limit") { it.prog() }.map { Mark(Sync.key(it.item), it.page, it.pages.coerceAtLeast(1), it.opened) }
    /** 이 기기와 다른 기기 가운데 나중에 읽은 위치 */
    fun progressOf(i: Item): Progress? { val p = progress(i.uri); val m = mark(i); return if (m != null && m.opened > (p?.opened ?: 0)) Progress(i, m.page, m.pages, m.opened) else p }
    /** 받은 위치를 적고, 이 기기가 아는 책이면 읽던 위치도 새것으로 바꾼다. 달라진 것이 있으면 true */
    fun receive(l: Collection<Mark>): Boolean {
        var changed = false
        tx {
            val had = query("SELECT * FROM remote") { it.mark() }.associateBy { it.key }
            l.filter { it.opened > (had[it.key]?.opened ?: 0) }.forEach { m -> changed = true; put("remote", ContentValues().apply { put("key", m.key); put("page", m.page); put("pages", m.pages); put("opened", m.opened) }) }
            if (changed) {
                val now = remote(); val mine = query("SELECT * FROM progress") { it.prog() }.associateBy { it.item.uri }
                (mine.values.map { it.item } + books()).distinctBy { it.uri }.forEach { i ->
                    val m = now[Sync.key(i)]
                    if (m != null && m.opened > (mine[i.uri]?.opened ?: 0)) put("progress", i.values().apply { put("page", m.page); put("pages", m.pages); put("opened", m.opened) })
                }
            }
        }
        return changed
    }

    // 책마다 다른 보기 방식
    fun look(uri: String) = query("SELECT data FROM look WHERE uri=?", uri) { it.getString(0) }.firstOrNull().orEmpty()
    fun setLook(uri: String, data: String) { if (data.isEmpty()) w.delete("look", "uri=?", arrayOf(uri)) else put("look", ContentValues().apply { put("uri", uri); put("data", data) }) }

    // 즐겨찾는 작가
    fun favs() = query("SELECT key FROM fav") { it.getString(0) }.toSet()
    fun setFav(name: String, on: Boolean) { if (on) put("fav", ContentValues().apply { put("key", Authors.key(name)); put("name", name) }) else w.delete("fav", "key=?", arrayOf(Authors.key(name))) }

    // 북마크
    fun bookmarks() = query("SELECT * FROM bookmark ORDER BY created DESC") { Bookmark(it.l("id"), it.item(), it.l("page").toInt(), it.l("created")) }
    fun addBookmark(i: Item, page: Int) { put("bookmark", i.values().apply { put("page", page); put("created", System.currentTimeMillis()) }) }
    fun removeBookmark(id: Long) { w.delete("bookmark", "id=?", arrayOf("$id")) }

    // 작가 수동 지정, 검색해 둔 책
    fun authorOverrides() = query("SELECT uri,name FROM author") { it.getString(0) to it.getString(1) }.toMap()
    fun setAuthor(uri: String, name: String?) { if (name.isNullOrBlank()) w.delete("author", "uri=?", arrayOf(uri)) else put("author", ContentValues().apply { put("uri", uri); put("name", name.trim()) }) }
    fun books() = query("SELECT * FROM book") { it.item() }
    fun replaceBooks(root: String, items: List<Item>) = tx {
        w.delete("book", "root=?", arrayOf(root))
        items.forEach { put("book", it.values().apply { put("root", root) }) }
    }

    /** 파일이 옮겨지면 읽던 위치, 북마크, 작가 지정도 따라간다. */
    fun moved(from: String, to: String) = tx {
        for (t in BY_URI) {
            w.delete(t, "uri=? OR substr(uri,1,?)=?", arrayOf(to, "${to.length + 1}", "$to/"))
            w.execSQL("UPDATE $t SET uri=? || substr(uri,?) WHERE uri=? OR substr(uri,1,?)=?", arrayOf<Any>(to, from.length + 1, from, from.length + 1, "$from/"))
        }
        w.execSQL("UPDATE book SET root=? WHERE root=?", arrayOf(to, from))
        val name = to.substringAfterLast('/')
        for (t in listOf("progress", "bookmark", "book")) w.execSQL("UPDATE $t SET name=? WHERE uri=?", arrayOf(name, to))
    }
    fun deleted(uri: String) = tx {
        for (t in BY_URI) w.delete(t, "uri=? OR substr(uri,1,?)=?", arrayOf(uri, "${uri.length + 1}", "$uri/"))
    }

    fun dump() = org.json.JSONObject().apply {
        for ((t, cols) in Backup.tables) put(t, org.json.JSONArray(query("SELECT ${cols.joinToString(",")} FROM $t") { c -> org.json.JSONObject().apply { cols.forEachIndexed { i, n -> put(n, if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) c.getLong(i) else c.getString(i) ?: "") } } }))
    }
    /** 지금 내용을 백업으로 바꾼다. 주소와 계정이 같은 서버의 비밀번호는 그대로 살린다. */
    fun restore(o: org.json.JSONObject) = tx {
        val old = servers()
        for ((t, cols) in Backup.tables) {
            w.delete(t, null, null)
            for (r in Backup.rows(o.optJSONArray(t))) put(t, ContentValues().apply {
                cols.forEach { n -> when (val v = r.opt(n)) { is Number -> put(n, v.toLong()); null -> {}; else -> put(n, v.toString()) } }
                if (t == "server") put("password", Secret.seal(old.firstOrNull { it.type == r.optString("type") && it.host == r.optString("host") && it.user == r.optString("user") }?.password.orEmpty()))
            })
        }
        w.delete("book", null, null)
    }

    private fun tx(f: () -> Unit) { w.beginTransaction(); try { f(); w.setTransactionSuccessful() } finally { w.endTransaction() } }
}

/** 서버 비밀번호는 기기 키스토어로 암호화해 저장한다. */
internal object Secret {
    private const val ALIAS = "gemi-server"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun seal(s: String): String {
        if (s.isEmpty()) return ""
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP)
    }
    fun open(s: String): String = if (s.isEmpty()) "" else runCatching {
        val b = Base64.decode(s, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        String(c.doFinal(b, 12, b.size - 12))
    }.getOrDefault("")
}
