package studio.audio

import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Find related seed artists from the artists near the top of their queues.
 * A listener can have ten albums in one sound and one track in another.
 * Different artists from the same neighbourhood must share an exposure budget.
 * This is intentionally local and independent of genre labels.
 */
internal class DiscoveryVariety(radios: List<TasteRadio>) {
    private val groups: Map<String, String>
    private val weights: Map<String, Double>
    private val used = hashMapOf<String, Int>()
    private val last = ArrayDeque<String>()

    init {
        val artists = radios.groupBy { it.seed.author }
        val vectors = artists.mapValues { (artist, queues) ->
            val total = hashMapOf<String, Double>()
            for (q in queues) {
                val row = hashMapOf(artist to 1.75)
                for ((i, song) in q.tracks.take(19).withIndex()) {
                    if (song.author.isEmpty()) continue
                    val weight = 1.0 / (1.0 + .075 * i)
                    row[song.author] = maxOf(row[song.author] ?: 0.0, weight)
                }
                for ((name, value) in row) total[name] = (total[name] ?: 0.0) + value / queues.size
            }
            total
        }
        // Down-weight an artist who occurs everywhere, then compare unit vectors.
        val counts = vectors.values.flatMap { it.keys }.groupingBy { it }.eachCount()
        for (vector in vectors.values) {
            var norm = 0.0
            for (entry in vector.entries) {
                val w = entry.value * sqrt(ln((vectors.size + 2.0) / (counts.getValue(entry.key) + 1.0)))
                norm += w*w
                entry.setValue(w)
            }
            val scale = sqrt(norm).coerceAtLeast(.0001)
            for (entry in vector.entries) entry.setValue(entry.value / scale)
        }
        val names = vectors.keys.toList()
        val parent = IntArray(names.size) { it }
        fun root(index: Int): Int {
            var n = index
            while (n != parent[n]) n = parent[n]
            return n
        }
        for (i in names.indices) for (j in 0 until i) {
            val a = vectors.getValue(names[i])
            val b = vectors.getValue(names[j])
            val similarity = a.entries.sumOf { it.value * (b[it.key] ?: 0.0) }
            val direct = names[i] in b || names[j] in a
            if (similarity >= .23 || (direct && similarity >= .135)) {
                parent[root(i)] = root(j)
            }
        }
        groups = names.indices.associate { names[it] to names[root(it)] }
        weights = radios.groupBy { group(it.seed) }.mapValues { (_, rows) ->
            sqrt(rows.size.toDouble()).coerceAtMost(4.0)
        }
    }

    fun group(reason: TasteSong) = groups[reason.author] ?: reason.author

    fun penalty(group: String): Double {
        val n = used[group] ?: return 0.0
        val spacing = if (group in last) 12.0 else 0.0
        return n * 9.0 / (weights[group] ?: 1.0) + spacing
    }

    fun choose(group: String) {
        used[group] = (used[group] ?: 0) + 1
        val gap = minOf(weights.size - 1, 3)
        if (gap > 0) {
            if (last.size >= gap) last.removeFirst()
            last.addLast(group)
        }
    }
}
