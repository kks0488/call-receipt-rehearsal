package callreceipt

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import kotlin.math.floor

// GRID ability identifiers for Cypher, Killjoy, Sage, Chamber, Deadlock, Vyse and Veto.
val sentinel = setOf(
    "spycam", "trapwire", "cyber-cage", "alarmbot", "nanoswarm", "turret", "lockdown",
    "barrier-orb", "slow-orb", "healing-orb", "resurrection", "trademark", "rendezvous",
    "headhunter", "tour-de-force", "barrier-mesh", "gravnet", "sonic-sensor", "annihilation",
    "arc-rose", "razorvine", "shear", "steel-garden", "chokehold", "interceptor", "crosscut", "evolution"
)

data class CastRef(val key: Key, val round: Int, val event: String)
@Serializable
data class Review(val series: String, val map: Int, val round: Int)
@Serializable
data class Cell(val x: Int, val y: Int, val reviews: List<Review>)
@Serializable
data class Omission(val series: String, val count: Int, val hits: Int, val repeats: Int, val outcome: String)
@Serializable
data class Positions(
    val ability: String, val rate: Rate, val cells: List<Cell>, val missing: List<Review>,
    val concentrated: Boolean, val drops: List<Omission>
) {
    val stable get() = concentrated && drops.isNotEmpty() && drops.all { it.outcome == "kept" }

    fun validate(pair: FilmPair): FilmPair {
        if (!stable || pair.repeat !in cells.first().reviews || cells.drop(1).none { pair.exception in it.reviews })
            throw RuleViolation("Select one repeated round and one exception from this report.")
        if (pair.finding !in listOf("Same", "Different", "Unknown") ||
            pair.label.length > 48 || (pair.label.isNotBlank() && !pair.verified))
            throw RuleViolation("Only name a cell you identified on film.")
        return pair.copy(label = pair.label.trim())
    }
}

@Serializable
data class FilmPair(
    val repeat: Review, val exception: Review, val finding: String,
    val verified: Boolean = false, val label: String = ""
)

@Serializable
private data class XY(val x: Double, val y: Double)
@Serializable
private data class Frame(val position: XY? = null)
@Serializable
private data class Point(
    @SerialName("grid_event_id") val id: String?,
    @SerialName("game_id") val game: String?,
    @SerialName("series_id") val series: String,
    @SerialName("in_grid") val linked: Boolean,
    val ability: String?, val quality: String, val interpolated: Frame?
)

private val decoder = Json { ignoreUnknownKeys = true }
typealias Bins = Map<String, Pair<Int, Int>>

// Match once per series. Check uniqueness before quality, including duplicate low-quality rows.
fun joinSeries(maps: List<MapCount>, load: (String) -> Sequence<String>): Bins {
    val sid = maps.first().game.series
    val refs = maps.filter { it.status == "True" }.flatMap { m -> m.casts.map { it.event to (m.game.id to it.key.cue) } }
        .groupBy({ it.first }, { it.second })
    if (refs.isEmpty()) return emptyMap()
    val points = load(sid).map { decoder.decodeFromString<Point>(it) }
        .filter { it.series == sid && it.linked && it.id in refs }.groupBy { it.id }
    fun center(cm: Double) = floor(cm / 500).toInt() * 500 + 250
    return refs.mapNotNull { (event, matches) ->
        val match = matches.singleOrNull() ?: return@mapNotNull null
        val p = points[event]?.singleOrNull()?.takeIf {
            it.quality == "ok" && it.game == match.first && it.ability == match.second
        }?.interpolated?.position ?: return@mapNotNull null
        event to (center(p.x) to center(p.y))
    }.toMap()
}

fun positions(maps: List<MapCount>, key: Key, bins: Map<String, Bins>): Positions {
    require(key.cue in sentinel)
    val groups = mutableMapOf<Pair<Int, Int>, MutableList<Review>>()
    val missing = mutableListOf<Review>()
    val samples = maps.filter { it.status == "True" && key.team in it.game.names && it.rounds(key.team, key.side) > 0 }.map { m ->
        val g = m.game
        val casts = m.casts.filter { it.key == key }
        check(casts.size == (m.counts[key]?.hits ?: 0))
        for (cast in casts) {
            val ref = Review(g.series, g.number, cast.round)
            val xy = bins[g.series]?.get(cast.event)
            if (xy == null) missing += ref else groups.getOrPut(xy) { mutableListOf() }.add(ref)
        }
        Sample(g.series, g.number, g.session, casts.size, m.rounds(key.team, key.side), 0, 0, g.names.getValue(key.team))
    }
    val cells = groups.map { (xy, refs) ->
        Cell(xy.first, xy.second, refs.sortedWith(compareBy({ it.series }, { it.map }, { it.round })))
    }.sortedWith(compareByDescending<Cell> { it.reviews.size }.thenBy { it.x }.thenBy { it.y })
    val original = cells.firstOrNull()?.reviews.orEmpty()
    fun drop(sid: String): Omission {
        val kept = original.filterNot { it.series == sid }
        val hits = samples.filterNot { it.series == sid }.sumOf { it.hits }
        val repeats = kept.distinctBy { it.series }.size
        val outcome = when {
            kept.size < 3 || repeats < 2 -> "held"
            kept.size * 2 > hits -> "kept"
            kept.size * 2 == hits && cells.drop(1).any { c -> c.reviews.count { it.series != sid } == kept.size } -> "tie"
            else -> "held"
        }
        return Omission(sid, kept.size, hits, repeats, outcome)
    }
    val drops = samples.groupBy { it.series }.entries.sortedByDescending { e -> e.value.sumOf { it.hits } }.map { drop(it.key) }
    return Positions(key.cue, rate(samples), cells, missing, drop("").outcome == "kept", drops)
}
