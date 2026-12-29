package callreceipt

import kotlinx.serialization.Serializable
import kotlin.math.floor

data class OpEvent(val player: String, val name: String, val ref: Review, val ms: Long, val x: Double?, val y: Double?)

@Serializable
data class OpReview(val ref: Review, val ms: Long)

@Serializable
data class OpCell(val x: Double, val y: Double, val reviews: List<OpReview>)

@Serializable
data class OpDrop(
    val series: String, val rounds: Int, val cellCount: Int, val bucketCount: Int,
    val cellSeries: Int, val passed: Boolean
)

@Serializable
data class OpBucket(
    val count: Int, val cells: List<OpCell>, val missing: List<OpReview>,
    val concentrated: Boolean, val stable: Boolean, val drops: List<OpDrop>
)

// first20 and second20 cover [0, 20000) and [20000, 40000) milliseconds respectively.
@Serializable
data class OpPlayer(
    val player: String, val name: String, val opening: OpBucket, val first20: OpBucket, val second20: OpBucket
)

@Serializable
data class OpProfile(val rounds: Int, val leader: String?, val players: List<OpPlayer>)

private fun operatorBucket(rounds: Map<String, Int>, totalRounds: Int, events: List<OpEvent>): OpBucket {
    // Conflicting coordinates at the earliest timestamp cannot establish a position.
    val observations = events.sortedWith(compareBy(
        { it.ref.series }, { it.ref.map }, { it.ref.round }, { it.ms }, { it.x }, { it.y }, { it.name }
    )).groupBy { it.ref }.values.map { hits ->
        val first = hits.first()
        if (hits.any { it.ms == first.ms && (it.x != first.x || it.y != first.y) })
            first.copy(x = null, y = null) else first
    }
    val groups = mutableMapOf<Pair<Double, Double>, MutableList<OpReview>>()
    val missing = mutableListOf<OpReview>()
    fun center(cm: Double) = floor(cm / 500.0) * 500.0 + 250.0
    for (event in observations) {
        val review = OpReview(event.ref, event.ms)
        val x = event.x
        val y = event.y
        if (x == null || y == null || !x.isFinite() || !y.isFinite()) missing += review
        else groups.getOrPut(center(x) to center(y)) { mutableListOf() }.add(review)
    }
    val cells = groups.map { (xy, reviews) -> OpCell(xy.first, xy.second, reviews) }
        .sortedWith(compareByDescending<OpCell> { it.reviews.size }.thenBy { it.x }.thenBy { it.y })
    val original = cells.firstOrNull()?.reviews.orEmpty()
    fun passes(remainingRounds: Int, cellCount: Int, bucketCount: Int, cellSeries: Int) =
        remainingRounds >= 12 && cellCount >= 3 && cellSeries >= 2 && cellCount.toLong() * 2 > bucketCount
    val concentrated = passes(totalRounds, original.size, observations.size, original.distinctBy { it.ref.series }.size)
    val drops = rounds.keys.sorted().map { series ->
        val kept = original.filterNot { it.ref.series == series }
        val remainingRounds = totalRounds - rounds.getValue(series)
        val bucketCount = observations.count { it.ref.series != series }
        val cellSeries = kept.distinctBy { it.ref.series }.size
        OpDrop(series, remainingRounds, kept.size, bucketCount, cellSeries,
            passes(remainingRounds, kept.size, bucketCount, cellSeries))
    }
    return OpBucket(observations.size, cells, missing, concentrated,
        concentrated && drops.isNotEmpty() && drops.all { it.passed }, drops)
}

// When names vary for one ID, use the lexicographically first name for deterministic output.
fun operatorProfile(rounds: Map<String, Int>, events: List<OpEvent>): OpProfile {
    val totalRounds = rounds.values.sum()
    val players = events.filter { it.ms in -1L..<40000L && it.ref.series in rounds }.groupBy { it.player }.map { (id, playerEvents) ->
        OpPlayer(id, playerEvents.minOf { it.name },
            operatorBucket(rounds, totalRounds, playerEvents.filter { it.ms == -1L }),
            operatorBucket(rounds, totalRounds, playerEvents.filter { it.ms in 0L..<20000L }),
            operatorBucket(rounds, totalRounds, playerEvents.filter { it.ms in 20000L..<40000L }))
    }.sortedWith(compareByDescending<OpPlayer> { it.opening.count }.thenBy { it.player })
    val first = players.firstOrNull()
    val leader = if (first != null && first.opening.count > 0 &&
        (players.size == 1 || first.opening.count > players[1].opening.count)) first.player else null
    return OpProfile(totalRounds, leader, players)
}
