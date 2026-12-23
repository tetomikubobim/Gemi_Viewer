package com.gemi.viewer.data

import java.net.URLEncoder

/** 로그에서 파일 이름, 경로, 서버 주소, 계정을 가리고 깃헙 이슈 주소를 만든다. */
object Redact {
    const val REPO = "https://github.com/tetomikubobim/Gemi_Viewer"
    private const val MEDIA = "zip|cbz|rar|cbr|7z|cb7|tar|cbt|epub|pdf|txt|jpe?g|jpe|jfif|a?png|gif|webp|bmp|avif|hei[cf]|tiff?|svg|ico|jxl|dng"
    private val url = Regex("""\b(?:smb|dav|https?)://[^\n"<>]*?(?=: |["\n<>]|$)""")
    private val path = Regex("""(?<![\w.])/(?:storage|sdcard|data|mnt)/[^\n"]*?(?=: |["\n]|$)""")
    private val unc = Regex("""\\\\[^\n"]+""")
    private val named = Regex("""((?:이미 있는 이름입니다|삭제하지 못했습니다|이동하지 못했습니다|옮길 수 없습니다|크기가 다릅니다|폴더를 읽을 수 없습니다): )([^\n]+)""")
    private val media = Regex("""[^\s"'/\\:<>]+\.($MEDIA)(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
    private val hostName = Regex("""host "[^"]*"""")
    private val ip4 = Regex("""(?<![\d.])\d{1,3}(?:\.\d{1,3}){3}(?![\d.])""")
    private val ip6 = Regex("""(?<![\w:])(?:[0-9a-fA-F]{0,4}:){3,}[0-9a-fA-F]{0,4}(?:%\w+)?""")
    private val ext = Regex("""\.($MEDIA)/?$""", RegexOption.IGNORE_CASE)

    private fun tag(s: String) = ext.find(s.trim())?.let { "<${it.groupValues[1].lowercase()} 파일>" } ?: "<이름>"

    /** @param names 경로 조각처럼 이미 알고 있는 이름  @param servers 서버 주소, 계정 등 */
    fun text(t: String, names: Collection<String>, servers: Collection<String>): String {
        var s = url.replace(t) { ext.find(it.value)?.let { _ -> tag(it.value) } ?: "<주소>" }
        s = path.replace(s) { tag(it.value) }
        s = unc.replace(s, "<주소>")
        s = named.replace(s) { it.groupValues[1] + tag(it.groupValues[2]) }
        fun hide(list: Collection<String>, by: (String) -> String) = list.map { it.trim() }.filter { it.length > 1 }.distinct().sortedByDescending { it.length }.forEach { w ->
            s = Regex("(?<![A-Za-z0-9])" + Regex.escape(w) + "(?![A-Za-z0-9])", RegexOption.IGNORE_CASE).replace(s) { by(w) }
        }
        hide(servers) { "<서버 정보>" }
        hide(names, ::tag)
        s = media.replace(s) { "<${it.groupValues[1].lowercase()} 파일>" }
        s = hostName.replace(s, "host <주소>")
        return ip6.replace(ip4.replace(s, "<주소>"), "<주소>")
    }

    /** 경로를 이루는 이름들. 저장소 위치나 서버 번호는 뺀다. */
    fun parts(uri: String?): List<String> = uri.orEmpty().removePrefix("/storage/emulated/0").let {
        if ("://" in it) it.substringAfter("://").substringAfter('/', "") else it
    }.split('/').filter { it.isNotBlank() }

    fun trace(e: Throwable, clean: (String) -> String): String = buildString {
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
        var c: Throwable? = e
        while (c != null && seen.size < 6 && seen.add(c)) {
            if (seen.size > 1) append("Caused by: ")
            append(c.javaClass.name)
            c.message?.let { append(": ").append(clean(it.take(2000))) }
            append('\n')
            c.stackTrace.take(40).forEach { append("at ").append(it).append('\n') }
            c = c.cause
        }
    }.trimEnd()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** 주소가 너무 길면 깃헙이 거부하므로, 원인 줄은 남기고 호출 순서부터 줄인다. */
    fun issue(title: String, log: String, limit: Int = 6500): Pair<String, Boolean> {
        fun url(l: String) = "$REPO/issues/new?labels=bug&title=${enc(title.take(120))}&body=${enc("**어떻게 하다가 났나요?**\n\n\n```\n$l\n```")}"
        url(log).let { if (it.length <= limit) return it to false }
        for (n in intArrayOf(25, 18, 12, 8, 5, 3)) {
            var run = 0
            val short = log.lines().filter { if (it.trimStart().startsWith("at ")) ++run <= n else { run = 0; true } }.joinToString("\n")
            url("$short\n(줄임)").let { if (it.length <= limit) return it to true }
        }
        var cut = log.length
        while (url(log.take(cut) + "\n(줄임)").length > limit) cut = cut * 9 / 10
        return url(log.take(cut) + "\n(줄임)") to true
    }
}
