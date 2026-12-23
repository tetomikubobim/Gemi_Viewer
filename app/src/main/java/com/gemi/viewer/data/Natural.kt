package com.gemi.viewer.data

/** 숫자를 값으로 비교하는 정렬: 2화 < 10화 */
object Natural : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            val x = a[i]; val y = b[j]
            if (x in '0'..'9' && y in '0'..'9') {
                val si = i; val sj = j
                while (i < a.length && a[i] in '0'..'9') i++
                while (j < b.length && b[j] in '0'..'9') j++
                val m = a.substring(si, i).trimStart('0'); val n = b.substring(sj, j).trimStart('0')
                if (m.length != n.length) return m.length - n.length
                val c = m.compareTo(n)
                if (c != 0) return c
            } else {
                val c = x.lowercaseChar().compareTo(y.lowercaseChar())
                if (c != 0) return c
                i++; j++
            }
        }
        val c = (a.length - i) - (b.length - j)
        return if (c != 0) c else a.compareTo(b)
    }
}
