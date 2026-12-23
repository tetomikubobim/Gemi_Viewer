package com.gemi.viewer

import com.gemi.viewer.data.Redact
import org.junit.Assert.*
import org.junit.Test
import java.net.URLDecoder

class RedactTest {
    private val servers = listOf("mynas.example.com", "hongid", "s3cret!", "WORKGROUP", "우리집 서버")
    private fun r(s: String, uri: String? = null) = Redact.text(s, Redact.parts(uri), servers)

    @Test fun hidesPathsButKeepsReason() {
        assertEquals("<zip 파일>: open failed: ENOENT (No such file or directory)", r("/storage/emulated/0/내 책/[홍길동] 바다 1.zip: open failed: ENOENT (No such file or directory)"))
        assertEquals("이미 있는 이름입니다: <cbz 파일>", r("이미 있는 이름입니다: 비밀 책 (2).cbz"))
        assertEquals("폴더를 읽을 수 없습니다: <이름>", r("폴더를 읽을 수 없습니다: /storage/1234-ABCD/비밀 폴더"))
        assertEquals("cannot decode <jpg 파일>", r("cannot decode 001.JPG"))
    }

    @Test fun hidesServers() {
        assertEquals("Unable to resolve host <주소>: No address", r("Unable to resolve host \"other.local\": No address"))
        assertEquals("Failed to connect to <서버 정보>/<주소>:445", r("Failed to connect to MyNas.example.com/192.168.0.12:445"))
        assertEquals("from /<주소> (port 1)", r("from /fe80::1c2d:3e4f:5a6b%wlan0 (port 1)"))
        for (s in listOf("smb://hongid:s3cret!@mynas.example.com/share/비밀 폴더/a.zip", "\\\\mynas\\share\\비밀", "login hongid s3cret! 우리집 서버에 실패", "https://mynas.example.com:8443/dav/%EB%B9%84 failed"))
            r(s).let { o -> for (w in listOf("hongid", "s3cret", "mynas", "비밀", "우리집", "%EB")) assertFalse("$s -> $o", w in o) }
    }

    @Test fun hidesKnownNames() {
        assertEquals("not found: <이름>/<이름>", r("not found: 비밀 폴더/Secret Title", "smb://3/비밀 폴더/Secret Title"))
        assertEquals(listOf("책", "a.zip"), Redact.parts("/storage/emulated/0/책/a.zip"))
        assertEquals("앱 0.3.0, 12:34:56", r("앱 0.3.0, 12:34:56"))
    }

    @Test fun traceKeepsCausesAndCleansThem() {
        val t = Redact.trace(RuntimeException("/sdcard/비밀.zip", java.io.IOException("hongid"))) { r(it) }
        assertTrue(t.startsWith("java.lang.RuntimeException: <zip 파일>\nat com.gemi.viewer.RedactTest"))
        assertTrue("Caused by: java.io.IOException: <서버 정보>" in t); assertFalse("비밀" in t)
        val a = RuntimeException("a"); val b = RuntimeException("b", a); a.initCause(b)
        assertTrue(Redact.trace(a) { it }.length < 20000)
    }

    @Test fun issueFitsAndKeepsCause() {
        val frames = (1..80).joinToString("\n") { "at com.gemi.viewer.very.long.name.Class$it.method(Source.kt:$it)" }
        val log = "제목\njava.lang.RuntimeException: 가\n$frames\nCaused by: java.io.IOException: 진짜 원인\n$frames"
        val (u, short) = Redact.issue("[오류] 책 열기", log)
        assertTrue(short); assertTrue(u.length <= 6500); assertTrue("진짜 원인" in URLDecoder.decode(u, "UTF-8"))
        Redact.issue("a&b=c #1", "x+y&z").let { (v, s) -> assertFalse(s); assertTrue("title=a%26b%3Dc%20%231&" in v); assertTrue("x%2By%26z" in v) }
        assertTrue(Redact.issue("t", "가".repeat(50000)).first.length <= 6500)
    }
}
