package com.store.autopost.text

import java.text.Normalizer
import java.util.Locale

object Fold {
    private val MARKS = Regex("\\p{M}+")
    private val INVISIBLE = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF\\u0640]")
    private val TOKEN_SPLIT = Regex("[^\\p{L}\\p{N}&]+")
    private val HAMZAS = Regex("[أإآ]")

    fun digits(s: String): String = buildString(s.length) {
        for (c in s) append(
            when (c) {
                in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                else -> c
            }
        )
    }

    fun clean(s: String): String =
        INVISIBLE.replace(digits(Normalizer.normalize(s, Normalizer.Form.NFKC)), "").trim()

    fun fold(s: String): String =
        MARKS.replace(Normalizer.normalize(clean(s), Normalizer.Form.NFD), "")
            .replace('ı', 'i').replace('ß', 's')
            .lowercase(Locale.ROOT)
            .replace(HAMZAS, "ا")
            .replace('ى', 'ي').replace('ة', 'ه')

    fun tokens(s: String): List<String> = s.split(TOKEN_SPLIT).filter { it.isNotEmpty() }
}

class PhraseTable(source: Map<String, String>) {
    private class Entry(val toks: List<String>, val value: String)

    private val entries = source.map { (k, v) -> Entry(Fold.tokens(Fold.fold(k)), v) }
        .filter { it.toks.isNotEmpty() }
        .sortedByDescending { it.toks.size * 1000 + it.toks.sumOf { t -> t.length } }

    fun extract(toks: MutableList<String>, all: Boolean = false): List<Pair<Int, String>> {
        val hits = mutableListOf<Pair<Int, String>>()
        for (e in entries) {
            val n = e.toks.size
            var i = 0
            while (i + n <= toks.size) {
                if (toks.subList(i, i + n) == e.toks) {
                    hits += i to e.value
                    for (k in i until i + n) toks[k] = BLANK
                    if (!all) return hits
                    break
                }
                i++
            }
        }
        return hits.sortedBy { it.first }
    }

    companion object { const val BLANK = "\u0000" }
}