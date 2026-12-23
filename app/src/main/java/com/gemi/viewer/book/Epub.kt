package com.gemi.viewer.book

import com.gemi.viewer.storage.Item
import com.gemi.viewer.storage.Kind
import com.gemi.viewer.storage.Vfs
import org.apache.commons.compress.archivers.zip.ZipFile

/** 글자로 된 EPUB 을 텍스트 줄로 바꾼다. 그림 위주의 EPUB 은 만화로 보고 null 을 돌려준다. */
object Epub {
    private var last: Pair<String, List<String>?>? = null

    @Synchronized fun lines(item: Item): List<String>? {
        val k = Books.key(item)
        last?.let { if (it.first == k) return it.second }
        val r = Vfs.of(item.uri).channel(item.uri).use { ch -> ZipFile.builder().setSeekableByteChannel(ch).get().use { z ->
            val all = z.entries.asSequence().filter { !it.isDirectory }.associateBy { it.name }
            // 쪽마다 그림 한 장뿐인 만화는 본문을 다 읽어 보지 않고 가려낸다
            val docs = all.values.filter { it.name.substringAfterLast('.').lowercase() in setOf("xhtml", "html", "htm") }
            if (all.keys.count(::image) >= docs.size * .8 && docs.sumOf { it.size } < docs.size * 2500L) null
            else text(all.keys) { n -> all[n]?.let { e -> z.getInputStream(e).use { it.readBytes() }.decodeToString() } }
        } }
        last = k to r
        return r
    }

    private fun image(n: String) = Kind.of(n.substringAfterLast('.', "").lowercase()) == Kind.IMAGE

    internal fun text(names: Set<String>, read: (String) -> String?): List<String>? {
        val opf = attr(tags(read("META-INF/container.xml") ?: return null, "rootfile").firstOrNull() ?: return null, "full-path") ?: return null
        val book = read(opf) ?: return null
        val href = tags(book, "item").associate { attr(it, "id") to attr(it, "href") }
        val out = ArrayList<String>()
        for (r in tags(book, "itemref")) {
            val h = href[attr(r, "idref")] ?: continue
            val l = plain(read(resolve(opf.substringBeforeLast('/', ""), h)) ?: continue)
            if (l.isNotEmpty()) { if (out.isNotEmpty()) { out += ""; out += "" }; out += l }
        }
        val images = names.count(::image)
        return out.takeIf { val n = it.sumOf(String::length); n >= 500 && n > images * 200 }
    }

    private fun tags(x: String, name: String) = Regex("<(?:\\w+:)?$name\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(x).map { it.value }.toList()
    private fun attr(tag: String, name: String) = Regex("\\s$name\\s*=\\s*(\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE).find(tag)?.let { unescape(it.groupValues[2] + it.groupValues[3]) }

    internal fun resolve(dir: String, href: String): String {
        val path = java.net.URLDecoder.decode(href.substringBefore('#').replace("+", "%2B"), "UTF-8")
        val out = ArrayList<String>()
        for (p in (if (path.startsWith("/")) path else "$dir/$path").split('/')) when (p) { "", "." -> {}; ".." -> out.removeLastOrNull(); else -> out += p }
        return out.joinToString("/")
    }

    private val drop = Regex("<(head|script|style|rt|rp)\\b[^>]*>.*?</\\1\\s*>|<!--.*?-->", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val breaks = Regex("<br\\b[^>]*>|</?(p|div|h[1-6]|li|tr|blockquote|section)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val tag = Regex("<[^>]*>")
    internal fun plain(html: String): List<String> = html.replace(drop, "").replace(Regex("\\s+"), " ").replace(breaks, "\n").replace(tag, "")
        .lines().map { unescape(it).trim { c -> c.isWhitespace() || c == '\u00a0' } }.filter { it.isNotEmpty() }

    private val named = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00a0", "hellip" to "…", "mdash" to "—", "ndash" to "–", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "middot" to "·")
    private fun unescape(s: String) = if ('&' !in s) s else Regex("&(#x?[0-9a-fA-F]+|\\w+);").replace(s) { m ->
        val v = m.groupValues[1]
        val code = if (v.startsWith("#x") || v.startsWith("#X")) v.drop(2).toIntOrNull(16) else if (v.startsWith("#")) v.drop(1).toIntOrNull() else null
        if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else named[v] ?: m.value
    }
}
