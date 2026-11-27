package com.example.samassist

import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * Decides which on-screen element the user meant by "tap <words>". Speech recognition rarely
 * matches screen text exactly ("sign-in" vs "sign in", "2" vs "two", "setting" vs "Settings"),
 * so this scores every labelled element and picks the closest, instead of needing an exact hit.
 */
object ScreenMatcher {

    /**
     * An element and one of its labels. [source] is 0 for text/description, 1 for a hint and
     * 2 for a view id, so real labels win ties. [windowRank] 0 is the app in front.
     */
    data class Labelled(
        val node: AccessibilityNodeInfo,
        val label: String,
        val clickable: Boolean,
        val windowRank: Int,
        val source: Int
    )

    data class Hit(val node: AccessibilityNodeInfo, val label: String)

    fun best(spoken: String, candidates: List<Labelled>): Hit? {
        val target = normalise(spoken)
        if (target.isEmpty()) return null

        val scored = candidates.mapNotNull { c ->
            val label = normalise(c.label)
            if (label.isEmpty()) return@mapNotNull null
            score(target, label)?.let { it to c }
        }
        val best = scored.minWithOrNull(
            compareBy<Pair<Int, Labelled>>(
                { it.first },
                { if (it.second.clickable) 0 else 1 },
                { it.second.source },
                { it.second.windowRank },
                { it.second.label.length }
            )
        ) ?: return null
        return Hit(best.second.node, best.second.label.trim())
    }

    /** The [count] labels most like [spoken], to tell the user what Sam can see instead. */
    fun closest(spoken: String, candidates: List<Labelled>, count: Int): List<String> {
        val target = normalise(spoken).replace(" ", "")
        return candidates.asSequence()
            .filter { it.source == 0 }
            .map { it.label.trim() }
            .filter { it.length in 2..40 }
            .distinct()
            .sortedByDescending { similarity(target, normalise(it).replace(" ", "")) }
            .take(count)
            .toList()
    }

    /** Lower is better; null means "not a match". */
    private fun score(target: String, label: String): Int? {
        if (label == target) return 0
        val targetWords = target.split(' ')
        val labelWords = label.split(' ')
        if (labelWords.size >= targetWords.size &&
            labelWords.subList(0, targetWords.size) == targetWords
        ) return 1 // "search" -> "Search Google"
        if (" $label ".contains(" $target ")) return 2 // whole words inside the label
        if (label.contains(target) && target.length >= 3) return 3
        if (targetWords.all { tw -> labelWords.any { similar(tw, it) } }) return 4 // all words, any order
        // Close spelling of the whole thing, e.g. "setting" -> "settings", "whatsapp" -> "whats app".
        val a = target.replace(" ", "")
        val b = label.replace(" ", "")
        if (b.length <= a.length * 2 && similarity(a, b) >= 0.75) return 5
        return null
    }

    private fun similar(a: String, b: String): Boolean =
        a == b || (a.length >= 4 && similarity(a, b) >= 0.8)

    private fun similarity(a: String, b: String): Double {
        val longest = maxOf(a.length, b.length)
        if (longest == 0) return 1.0
        return 1.0 - levenshtein(a, b).toDouble() / longest
    }

    private fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    private val numberWords = mapOf(
        "zero" to "0", "one" to "1", "two" to "2", "three" to "3", "four" to "4",
        "five" to "5", "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9", "ten" to "10"
    )

    /** Lowercase, punctuation to spaces, "two" -> "2", single spaces. */
    fun normalise(s: String): String =
        s.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .split(' ')
            .filter { it.isNotEmpty() }
            .joinToString(" ") { numberWords[it] ?: it }
}
