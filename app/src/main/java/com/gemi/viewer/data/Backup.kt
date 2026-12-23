package com.gemi.viewer.data

import org.json.JSONArray
import org.json.JSONObject

/** 설정, 책장, 읽은 위치, 북마크, 서버 목록을 파일 하나로. 비밀번호와 토큰은 넣지 않는다. */
object Backup {
    fun export(): String = JSONObject().put("gemi", 1).put("prefs", Prefs.dump()).put("tables", Db.dump()).toString(1)

    fun import(text: String) {
        val o = runCatching { JSONObject(text) }.getOrNull()?.takeIf { it.optInt("gemi") == 1 } ?: throw com.gemi.viewer.storage.StorageException("Gemi Viewer 백업 파일이 아닙니다")
        // 둘 다 있는지 먼저 확인해서, 잘린 파일 때문에 책장만 지워지는 일이 없게 한다
        val tables = o.getJSONObject("tables"); val prefs = o.getJSONObject("prefs")
        if (Backup.tables.keys.any { it !in later && !tables.has(it) }) throw com.gemi.viewer.storage.StorageException("백업 파일이 손상됐습니다")
        Db.restore(tables)
        Prefs.restore(prefs)
    }

    val tables = mapOf("server" to listOf("id", "type", "name", "host", "port", "path", "https", "domain", "user"), "shelf" to listOf("uri"),
        "progress" to listOf("uri", "name", "dir", "size", "time", "page", "pages", "opened"), "bookmark" to listOf("uri", "name", "dir", "size", "time", "page", "created"), "author" to listOf("uri", "name"), "fav" to listOf("key", "name"), "look" to listOf("uri", "data"))
    /** 0.5.0 전의 백업에는 없는 것 */
    private val later = setOf("fav", "look")
    fun rows(a: JSONArray?) = a?.let { (0 until it.length()).map(it::getJSONObject) }.orEmpty()
}
