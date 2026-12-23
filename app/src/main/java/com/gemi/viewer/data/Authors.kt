package com.gemi.viewer.data

/** 파일/폴더 이름에서 작가를 찾는다. */
object Authors {
    data class Found(val names: List<String>, val sure: Boolean)

    private val extension = Regex("""\.(zip|cbz|rar|cbr|7z|cb7|tar|cbt|epub|pdf|txt)$""", RegexOption.IGNORE_CASE)
    private val leadingParen = Regex("""^\s*[(（][^)）]*[)）]\s*""")
    private val bracket = Regex("""[\[【]([^\]】]+)[\]】]""")
    private val inner = Regex("""^(.*?)\s*[(（]([^)）]+)[)）]\s*$""")
    private val code = Regex("""^([rbv]j\d+|\d[\d\s.\-_~]*(p|px|k|kbps|화|권|장)?|v(ol)?\.?\s*\d+|x\d+)$""", RegexOption.IGNORE_CASE)
    private val noise = setOf(
        "digital", "dl版", "dl", "korean", "korea", "kor", "ko", "한국어", "한글", "번역", "한글화", "japanese", "jpn", "일본어",
        "english", "eng", "chinese", "중국어", "완결", "연재중", "연재", "완", "단편", "무수정", "uncensored", "decensored",
        "colorized", "컬러", "흑백", "ongoing", "complete", "텍본", "만화", "소설", "고화질", "스캔", "scan", "artbook", "화보",
    )
    private val separators = Regex("""\s*[,、，&＆]\s*""")

    fun key(name: String) = name.lowercase().filterNot { it.isWhitespace() }

    private fun usable(s: String) = s.isNotBlank() && s.length <= 60 && s.lowercase().trim() !in noise && !code.matches(s.trim())

    private fun clean(s: String) = s.trim().trim('_', '-', ' ')

    fun parse(fileName: String): Found? {
        var s = fileName.replace(extension, "").trim()
        while (leadingParen.containsMatchIn(s)) {
            val rest = s.replaceFirst(leadingParen, "")
            if (rest.isBlank()) break
            s = rest
        }
        // [서클 (작가)] 제목 / [작가] 제목. 태그 괄호는 건너뛴다.
        var at = 0
        while (true) {
            val m = bracket.matchAt(s, at) ?: break
            val body = m.groupValues[1].trim()
            if (usable(body)) {
                val artist = inner.matchEntire(body)?.groupValues?.get(2)?.takeIf(::usable) ?: body
                val names = artist.split(separators).map(::clean).filter(::usable)
                if (names.isNotEmpty()) return Found(names.distinctBy(::key), true)
            }
            at = m.range.last + 1
            while (at < s.length && s[at].isWhitespace()) at++
        }
        // 제목_작가, 작가 - 제목: 단독으로는 확신할 수 없다
        val dash = s.split(" - ", limit = 2)
        if (dash.size == 2 && dash[0].length <= 30) clean(dash[0]).takeIf(::usable)?.let { return Found(listOf(it), false) }
        val tail = clean(s.substringAfterLast('_', ""))
        if (tail.length in 2..20 && usable(tail)) return Found(listOf(tail), false)
        return null
    }

    /**
     * 확실한 표기는 그대로, 애매한 표기는 다른 파일에서도 같은 이름이 나올 때만 작가로 인정한다.
     * 이름에 작가가 없으면 상위 폴더의 확실한 표기를 물려받는다.
     */
    fun <T> group(items: List<T>, name: (T) -> String, parent: (T) -> String?, override: (T) -> String? = { null }): Map<String, List<T>> {
        val out = LinkedHashMap<String, MutableList<T>>()
        names(items, name, parent, override).forEachIndexed { i, l -> l.forEach { out.getOrPut(it) { ArrayList() } += items[i] } }
        return out
    }

    /** 항목마다 찾은 작가들. 표기가 조금 달라도 같은 작가면 같은 이름으로 나온다. */
    fun <T> names(items: List<T>, name: (T) -> String, parent: (T) -> String?, override: (T) -> String? = { null }): List<List<String>> {
        val found = items.map { parse(name(it)) }
        val count = HashMap<String, Int>()
        val certain = HashSet<String>()
        found.forEach { f -> f?.names?.forEach { n -> count.merge(key(n), 1, Int::plus); if (f.sure) certain += key(n) } }
        val label = LinkedHashMap<String, String>()
        return items.mapIndexed { i, item ->
            val f = found[i]
            val names = override(item)?.let { listOf(it) }
                ?: f?.takeIf { it.sure }?.names
                ?: parent(item)?.let(::parse)?.takeIf { it.sure }?.names
                ?: f?.names?.filter { key(it) in certain || count.getValue(key(it)) >= 2 }
                ?: emptyList()
            names.map { n -> label.getOrPut(key(n)) { n } }.distinct()
        }
    }

    /** 작가 이름순. 같은 작가끼리는 언제나 제목순이고, 작가를 모르는 것은 맨 뒤에 둔다. */
    fun <T> order(author: (T) -> String?, name: (T) -> String, desc: Boolean): Comparator<T> {
        val by = compareBy<T, String>(Natural) { author(it).orEmpty() }
        return compareBy<T> { author(it) == null }.then(if (desc) by.reversed() else by).thenBy(Natural, name)
    }

    /** 작가 목록의 순서. 즐겨찾는 작가(key)가 먼저고, 작품 수가 같으면 이름순이다. */
    fun <T> sort(groups: Collection<Map.Entry<String, List<T>>>, byCount: Boolean, desc: Boolean, favs: Set<String> = emptySet()): List<Map.Entry<String, List<T>>> {
        val name = compareBy<Map.Entry<String, List<T>>, String>(Natural) { it.key }
        val count = compareBy<Map.Entry<String, List<T>>> { it.value.size }
        val by = if (byCount) (if (desc) count.reversed() else count).then(name) else if (desc) name.reversed() else name
        return groups.sortedWith(compareBy<Map.Entry<String, List<T>>> { key(it.key) !in favs }.then(by))
    }
}
