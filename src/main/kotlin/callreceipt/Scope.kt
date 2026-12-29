package callreceipt

import kotlinx.serialization.Serializable

@Serializable
data class Rate(val hits: Int, val rounds: Int, val repeats: Int, val series: Int) {
    val eligible get() = rounds >= 12 && hits >= 3 && repeats >= 2
    fun fields() = listOf(hits, rounds, repeats, series)
}

fun rate(samples: List<Sample>): Rate {
    val observed = samples.filter { it.hits > 0 }
    return Rate(
        samples.sumOf { it.hits }, samples.sumOf { it.rounds },
        observed.distinctBy { it.series }.size, samples.distinctBy { it.series }.size
    )
}

@Serializable
data class Leaders(val side: String, val ability: String, val all: String, val latest: String, val common: Int)

/** Rank the intersection only. A tie must not turn into an apparent change of leader. */
fun leaders(rows: List<Finding>): List<Leaders> = rows.filter { it.call != null && it.latest.eligible }
    .groupBy { it.side to it.ability }.mapNotNull { (key, common) ->
        if (common.size < 2) return@mapNotNull null
        fun winner(rate: (Finding) -> Rate): String? {
            val ordered = common.sortedWith { a, b ->
                val x = rate(a)
                val y = rate(b)
                (y.hits.toLong() * x.rounds).compareTo(x.hits.toLong() * y.rounds)
            }
            val a = rate(ordered[0])
            val b = rate(ordered[1])
            return ordered.first().map.takeUnless { a.hits.toLong() * b.rounds == b.hits.toLong() * a.rounds }
        }
        Leaders(key.first, key.second, winner { rate(it.samples) } ?: return@mapNotNull null,
            winner { it.latest } ?: return@mapNotNull null, common.size)
    }

@Serializable
data class MapDrop(val series: String, val left: Rate, val right: Rate, val outcome: String)

@Serializable
data class Comparison(
    val side: String, val ability: String, val latest: Boolean,
    val left: String, val right: String, val drops: List<MapDrop>
)

fun comparePair(left: Finding, right: Finding, name: String?): Comparison {
    fun selected(r: Finding) = r.samples.filter { name == null || it.teamName == name }
    val a = selected(left)
    val b = selected(right)
    val ids = (a + b).groupBy { it.series }.entries.sortedByDescending { e -> e.value.sumOf { it.hits } }
    val drops = ids.map { (sid, _) ->
        val x = rate(a.filterNot { it.series == sid })
        val y = rate(b.filterNot { it.series == sid })
        val delta = x.hits.toLong() * y.rounds - y.hits.toLong() * x.rounds
        MapDrop(sid, x, y, when {
            !x.eligible || !y.eligible -> "held"
            delta == 0L -> "tie"
            delta > 0 -> "kept"
            else -> "reversed"
        })
    }
    return Comparison(left.side, left.ability, name != null, left.map, right.map, drops)
}

fun comparisons(rows: List<Finding>, team: Opponent): List<Comparison> =
    rows.filter { it.call != null && it.latest.eligible }.groupBy { it.side to it.ability }.values
        .filter { it.size >= 2 }.flatMap { group ->
            listOf(null, team.name).mapNotNull { name ->
                fun scoped(r: Finding) = if (name == null) rate(r.samples) else r.latest
                val pair = group.sortedWith(compareByDescending<Finding> {
                    scoped(it).hits.toDouble() / scoped(it).rounds
                }.thenByDescending { scoped(it).hits }.thenBy { it.map })
                val x = scoped(pair[0])
                val y = scoped(pair[1])
                if (x.hits.toLong() * y.rounds == y.hits.toLong() * x.rounds) null
                else comparePair(pair[0], pair[1], name)
            }
        }
