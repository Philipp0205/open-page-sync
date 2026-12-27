package org.openpagesync.app

/** Natural ordering: digit runs compare by value, so "chapter 2" < "chapter 10". Case-insensitive. */
object NaturalSort : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isDigit() && b[j].isDigit()) {
                val si = i
                val sj = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val na = a.substring(si, i).trimStart('0')
                val nb = b.substring(sj, j).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                // equal value: fewer leading zeros first, for a stable total order
                val z = (i - si) - (j - sj)
                if (z != 0) return z
            } else {
                val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        val c = (a.length - i) - (b.length - j)
        return if (c != 0) c else a.compareTo(b)
    }
}
