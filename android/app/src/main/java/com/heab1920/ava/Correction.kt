package com.heab1920.ava

/**
 * Word correction: the user fixes one word, and AVA finds the same mistake elsewhere in the transcript.
 *
 * Matching works on a normalized "core" of each word: Arabic ي/ك become Persian ی/ک, the half-space (ZWNJ),
 * tatweel and short-vowel marks are dropped, Latin is lower-cased, and punctuation around the word is set aside
 * (and put back after replacing). Two cores match when they are equal, or, for words of 4+ letters, when they
 * differ by a small edit distance (about one letter in five), which catches the model's usual near-misses.
 */
object Correction {
    private val edgePunct = Regex("^([\\p{P}\\p{S}«»]*)(.*?)([\\p{P}\\p{S}«»]*)$")

    /** Splits "«کلمه»،" into ("«", "کلمه", "»،"). */
    fun split(word: String): Triple<String, String, String> {
        val m = edgePunct.find(word) ?: return Triple("", word, "")
        return Triple(m.groupValues[1], m.groupValues[2], m.groupValues[3])
    }

    fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            when (c) {
                'ي', 'ى' -> sb.append('ی')
                'ك' -> sb.append('ک')
                'ة' -> sb.append('ه')
                'أ', 'إ', 'ٱ' -> sb.append('ا')
                'ؤ' -> sb.append('و')
                '\u200c', '\u200d', '\u0640' -> {}           // ZWNJ, ZWJ, tatweel
                in '\u064B'..'\u0652', '\u0670' -> {}      // harakat
                else -> sb.append(c.lowercaseChar())
            }
        }
        return sb.toString()
    }

    fun levenshtein(a: String, b: String, limit: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i; var rowMin = cur[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                if (cur[j] < rowMin) rowMin = cur[j]
            }
            if (rowMin > limit) return limit + 1
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    fun similar(aCore: String, bCore: String): Boolean {
        val a = normalize(aCore); val b = normalize(bCore)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val len = maxOf(a.length, b.length)
        if (len < 4) return false
        val limit = maxOf(1, len / 5)
        return levenshtein(a, b, limit) <= limit
    }

    /** Indices (into [words]) of other words that look like the same mistake as words[index]. */
    fun findSimilar(words: List<Word>, index: Int): List<Int> {
        val core = split(words[index].text).second
        if (core.isBlank()) return emptyList()
        return words.indices.filter { i ->
            i != index && !words[i].text.contains('\n') && similar(core, split(words[i].text).second)
        }
    }

    /** Replaces the core of words at [indices] with [newCore], keeping each word's own punctuation and timing. */
    fun apply(words: List<Word>, indices: Collection<Int>, newCore: String): List<Word> {
        val set = indices.toHashSet()
        return words.mapIndexed { i, w ->
            if (i !in set) w else {
                val (pre, _, post) = split(w.text)
                w.copy(text = pre + newCore.trim() + post)
            }
        }
    }
}
