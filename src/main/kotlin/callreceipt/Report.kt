package callreceipt

import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class Opponent(val id: String, val name: String, val series: Int)

@Serializable
data class Sample(
    val series: String, val number: Int, val session: Int, val hits: Int, val rounds: Int,
    val first: Int, val tied: Int, val teamName: String
)

@Serializable
data class Finding(
    val map: String, val side: String, val ability: String, val cue: String,
    val hits: Int, val rounds: Int, val first: Int, val tied: Int,
    val repeats: Int, val series: Int, val samples: List<Sample>, val call: String?, val latest: Rate
) {
    fun drill(opponent: Opponent, current: Boolean = false): Conditions {
        val data = if (current) latest else rate(samples)
        if (!data.eligible) throw RuleViolation("This scope has too few observations.")
        val scope = if (current) "Latest name" else "All names"
        val suggestion = call ?: throw RuleViolation("Choose a repeated opening with enough evidence.")
        val action = if (side == "defender") "entry" else "the retake"
        return Conditions(
            "${opponent.id}/$map/$side/$ability" + if (current) "/latest" else "", "Read the $cue cue",
            "${opponent.name} (ID ${opponent.id}) · ${map.replaceFirstChar { it.uppercase() }} · ${if (side == "defender") "Defense" else "Attack"} · $scope · ${data.hits}/${data.rounds} rounds · ${data.repeats}/${data.series} series with a hit.",
            cue, listOf("When $cue appears", "After cover confirms"), suggestion,
            listOf("00:00 Prepare for $action", "00:01 $cue appears", "00:04 Cover can confirm contact"),
            "GRID aggregate · simulated response"
        )
    }
}

@Serializable
data class Meeting(val rival: String, val series: String, val name: String, val maps: List<String>)

@Serializable
data class Report(
    val team: Opponent, val included: Int, val total: Int, val invalid: Int, val mismatched: Int,
    val rounds: Int, val rows: List<Finding>, val aliases: List<String>, val leaders: List<Leaders>,
    val comparisons: List<Comparison>, val sentinels: List<String>, val meetings: List<Meeting>,
    // Display labels for round selectors, independent of the Cloud9 matchup filter.
    val rivals: Map<String, String>
)

private fun suggestion(id: String, cue: String): String {
    val response = when (id) {
        "haunt", "recon-bolt", "spycam", "zero-point" -> "Break sight"
        "trapwire", "alarmbot", "turret", "razorvine", "sonic-sensor", "shear" -> "Check the choke"
        "sky-smoke", "dark-cover", "cyber-cage", "poison-cloud", "cloudburst", "ruse" -> "Hold the smoke edge"
        "flashpoint", "guiding-light", "flash-drive", "blindside", "curveball" -> "Turn the flash"
        "guided-salvo", "shock-bolt", "paint-shells", "fault-line", "relay-bolt", "nanoswarm" -> "Give space"
        else -> "Call contact"
    }
    return "$cue spotted. $response. Hold until cover confirms, then move."
}

fun summarize(team: Opponent, maps: List<MapCount>): Report {
    val all = maps.filter { team.id in it.game.names }
    val good = all.filter { it.status == "True" }
    val abilities = good.flatMap { it.counts.keys }.filter { it.team == team.id && it.cue != "-" }
        .map { it.cue }.distinct()
    val rows = mutableListOf<Finding>()
    for ((map, group) in good.groupBy { it.game.map }) {
        for (side in listOf("attacker", "defender")) {
            val games = group.filter { it.rounds(team.id, side) > 0 }.sortedByDescending { it.game.date }
            if (games.isEmpty()) continue
            for (ability in abilities) {
                val key = Key(team.id, side, ability)
                val samples = games.map { result ->
                    val c = result.counts[key] ?: Count()
                    Sample(
                        result.game.series, result.game.number, result.game.session, c.hits,
                        result.rounds(team.id, side), c.first, c.tied, result.game.names.getValue(team.id)
                    )
                }
                val (hits, n, repeats, series) = rate(samples)
                val cue = ability.split('-').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
                val call = if (n >= 12 && hits >= 3 && repeats >= 2) suggestion(ability, cue) else null
                rows += Finding(
                    map, side, ability, cue, hits, n, samples.sumOf { it.first }, samples.sumOf { it.tied },
                    repeats, series, samples, call, rate(samples.filter { it.teamName == team.name })
                )
            }
        }
    }
    return Report(
        team, good.size, all.size, all.count { it.status == "False" }, all.count { it.status == "Mismatch" },
        good.sumOf { it.game.score }, rows.sortedWith(compareByDescending<Finding> { it.hits.toDouble() / it.rounds }
            .thenByDescending { it.hits }.thenBy { it.map }.thenBy { it.side }.thenBy { it.ability }),
        good.map { it.game.names.getValue(team.id) }.distinct().filter { it != team.name }, leaders(rows),
        comparisons(rows, team), sentinel.filter { it in abilities },
        good.groupBy { it.game.series }.mapNotNull { (sid, games) ->
            val g = games.first().game
            val rival = g.names.filterKeys { it != team.id }.values.firstOrNull { it in setOf("Cloud9", "Cloud9 GC") }
                ?: return@mapNotNull null
            Meeting(rival, sid, g.names.getValue(team.id), games.sortedBy { it.game.number }.map { it.game.map })
        }.sortedByDescending { it.series },
        good.associate { it.game.series to it.game.names.filterKeys { id -> id != team.id }.values.firstOrNull().orEmpty() }
    )
}

@Serializable
data class Progress(val read: Int, val total: Int, val ready: Boolean, val prepared: Boolean)

private fun sha256(bytes: ByteArray): String =
    java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))

// Rows follow the verified index, grouped by team and series. Only totals go
// into summarize. Never use these rows as evidence for a round or a location.
internal fun openingCounts(games: List<Game>): Map<String, List<MapCount>> {
    val bytes = Official::class.java.getResourceAsStream("/opening-counts.txt")?.use { it.readBytes() }
        ?: return emptyMap()
    if (sha256(bytes) != "c4a3823533cba491804b7513929a87ec265fbf8d026d5a5984fbe837b9647982")
        return emptyMap()
    val rows = bytes.decodeToString().trimEnd().lines().iterator()
    val result = listOf("55796", "55259", "81").associateWith { team ->
        games.filter { team in it.names }.groupBy { it.series }.values.flatten().map { game ->
            val fields = rows.next().split(' ')
            val counts = fields.drop(1).associate { field ->
                val (side, ability, hits, first, tied) = field.split(':')
                Key(team, if (side == "a") "attacker" else "defender", ability) to
                    Count(hits.toInt(), first.toInt(), tied.toInt())
            }
            MapCount(game, fields.first(), counts)
        }
    }
    check(!rows.hasNext())
    return result
}

class ScoutBook(
    games: List<Game>,
    private val totals: Map<String, List<MapCount>> = emptyMap(),
    private val readRefs: ((Game, String, Int) -> List<CastRef>)? = null,
    private val loadPoints: (String) -> Sequence<String>,
    private val readSights: ((Game, String, Int) -> List<Sight>)? = null,
    private val read: (String) -> List<MapCount>
) {
    private val schedule = games.flatMap { g -> g.names.keys.map { it to g } }.groupBy({ it.first }, { it.second })
    val teams = schedule.map { (id, list) ->
        Opponent(id, list.maxBy { it.date }.names.getValue(id), list.distinctBy { it.series }.size)
    }.sortedBy { it.name.lowercase() }
    private val cache = ConcurrentHashMap<String, List<MapCount>>()
    private val reports = ConcurrentHashMap<String, Report>()
    private val workers = Dispatchers.IO.limitedParallelism(2)
    private val series = schedule.mapValues { (_, games) -> games.map { it.series }.distinct() }
    private val locks = schedule.mapValues { Mutex() }
    private val prepared = ConcurrentHashMap.newKeySet<String>()

    fun progress(id: String): Progress {
        val ids = series.getValue(id)
        val ready = reports.containsKey(id)
        return Progress(if (ready) ids.size else ids.count(cache::containsKey), ids.size, ready, ready && id in prepared)
    }

    suspend fun prepare(id: String) {
        report(id)
        when (id) {
            "55796" -> layers(id, "haven", "defender", true)
            "55259" -> {
                operators(id, "ascent", "defender", false, warming = true)
                operators(id, "ascent", "defender", true, warming = true)
            }
        }
        prepared.add(id)
    }

    suspend fun report(id: String): Report = locks.getValue(id).withLock {
        coroutineScope {
            reports[id]?.let { return@coroutineScope it }
            val team = teams.single { it.id == id }
            val maps = totals[id] ?: series.getValue(id).map { sid ->
                async(workers) { cache.computeIfAbsent(sid, read) }
            }.awaitAll().flatten()
            summarize(team, maps).also { reports[id] = it }
        }
    }

    // A summary has no casts or inventory. Fetch only the verified series
    // for the requested map and scope, in the original schedule order.
    private suspend fun evidence(team: Opponent, arena: String, latest: Boolean): List<MapCount> = coroutineScope {
        val selected = schedule.getValue(team.id).filter {
            it.map == arena && (!latest || it.names[team.id] == team.name)
        }
        val ids = selected.filter { it.valid }.map { it.series }.distinct()
        ids.map { sid -> async(workers) { cache.computeIfAbsent(sid, read) } }
            .awaitAll().flatten().filter { it.game in selected }
    }

    private val profiles = ConcurrentHashMap<String, OpProfile>()

    // Both name scopes are requested by the walkthrough. Publish neither
    // until both complete profiles, including review references, match.
    private val operatorPins = mapOf(
        "55259/ascent/defender" to "3038e4d256ef9a9857ac92e5621734ae9e3650eb07759ac7d3d2468b04b4eece",
        "81/haven/defender" to "44e19e3402cce243bc12b38c62b9a7bffa597793898f1ecd3ac27d6a709b1754"
    )
    private val operatorLocks = operatorPins.mapValues { Mutex() }

    private suspend fun previewOperators(
        team: Opponent, arena: String, prefix: String, warming: Boolean
    ) = coroutineScope {
        val reader = readSights ?: return@coroutineScope
        val counts = totals[team.id] ?: return@coroutineScope
        // Queue at most two speculative reads. A user choosing a different
        // map can then run after the active pair instead of the whole preview.
        val admission = if (warming) Semaphore(2) else null
        val maps = counts.filter {
            it.status == "True" && it.game.map == arena && it.rounds(team.id, "defender") > 0
        }.map { m ->
            fun load() = m.copy(sights = reader(m.game, team.id, m.rounds(team.id, "defender")))
            if (admission == null) async(workers) { load() }
            else async { admission.withPermit { withContext(workers) { load() } } }
        }.awaitAll()
        val all = profileFor(maps, team.id, "defender")
        val current = profileFor(maps.filter { it.game.names[team.id] == team.name }, team.id, "defender")
        val json = kotlinx.serialization.json.Json
        val bytes = (json.encodeToString(all) + json.encodeToString(current)).toByteArray()
        if (sha256(bytes) == operatorPins[prefix]) {
            profiles["$prefix/false"] = all
            profiles["$prefix/true"] = current
        }
    }

    suspend fun operators(
        id: String, arena: String, side: String, latest: Boolean, warming: Boolean = false
    ): OpProfile {
        require(id in schedule && side in setOf("attacker", "defender"))
        val report = report(id)
        require(report.rows.any { it.map == arena && it.side == side })
        val prefix = "$id/$arena/$side"
        val key = "$prefix/$latest"
        profiles[key]?.let { return it }
        operatorLocks[prefix]?.withLock {
            profiles[key]?.let { return it }
            try {
                previewOperators(report.team, arena, prefix, warming)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalArgumentException) {
                // Unfamiliar compact layout. Re-read with the complete parser below.
            }
            profiles[key]?.let { return it }
        }
        val maps = evidence(report.team, arena, latest)
        return profileFor(maps, id, side).also { profiles[key] = it }
    }

    private val bins = ConcurrentHashMap<String, Bins>()
    private val layers = ConcurrentHashMap<String, List<Positions>>()

    private val previewLock = Mutex()

    // This pinned preview needs a verified round list as well as the
    // frequency totals. Refuse the short path on any difference in the
    // game, round, ability, event ID, or their order.
    private suspend fun preview(report: Report): List<Positions>? = coroutineScope {
        val reader = readRefs ?: return@coroutineScope null
        val team = report.team
        val counts = totals[team.id] ?: return@coroutineScope null
        val maps = counts.filter {
            it.status == "True" && it.game.map == "haven" && it.game.names[team.id] == team.name &&
                it.rounds(team.id, "defender") > 0
        }.map { m ->
            async(workers) {
                val expected = m.counts.entries.sumOf { (key, count) ->
                    if (key.side == "defender" && key.cue in sentinel) count.hits else 0
                }
                if (expected == 0) m else m.copy(casts = reader(m.game, team.id, expected))
            }
        }.awaitAll()
        val ordered = buildString {
            for (m in maps) for (c in m.casts) appendLine("${m.game.id}:${c.round}:${c.key.cue}:${c.event}")
        }
        val pin = when (team.id) {
            "55796" -> "8a70ee19f44d47926facb0bc5581655c4e7dac47cc6c322f1f6f44d5bd08e260"
            "81" -> "777ab14638087e8ed686f00d54c2657ca12f99f5a967576766a65b02648395b2"
            else -> return@coroutineScope null
        }
        if (sha256(ordered.toByteArray()) != pin) return@coroutineScope null
        // Never populate the full-series cache with a partial set of refs.
        val cells = maps.filter { it.casts.isNotEmpty() }.map { m ->
            async(workers) {
                val refs = m.casts.map { it.event }.toSet()
                m.game.series to joinSeries(listOf(m)) { sid ->
                    loadPoints(sid).filter { line ->
                        // Only skip a known unrelated ID in the verified compact layout.
                        val marker = "\"grid_event_id\":\""
                        val start = line.indexOf(marker)
                        val end = line.indexOf('"', start + marker.length)
                        start < 0 || end < 0 || line.substring(start + marker.length, end) in refs
                    }
                }
            }
        }.awaitAll().toMap()
        report.sentinels.map { positions(maps, Key(team.id, "defender", it), cells) }
    }

    suspend fun layers(id: String, arena: String, side: String, latest: Boolean): List<Positions> = coroutineScope {
        val key = "$id/$arena/$side" + if (latest) "/latest" else ""
        layers[key]?.let { return@coroutineScope it }
        require(id in schedule && side in setOf("attacker", "defender"))
        val report = report(id)
        require(report.rows.any { it.map == arena && it.side == side })
        if (key in setOf("55796/haven/defender/latest", "81/haven/defender/latest") && readRefs != null) {
            previewLock.withLock {
                layers[key]?.let { return@coroutineScope it }
                val result = try {
                    preview(report)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IllegalArgumentException) {
                    null
                }
                if (result != null) {
                    layers[key] = result
                    return@coroutineScope result
                }
            }
        }
        val maps = evidence(report.team, arena, latest)
            .filter { it.status == "True" && it.rounds(id, side) > 0 }
        maps.filter { m -> m.casts.any { it.key.team == id && it.key.side == side } }
            .map { it.game.series }.distinct().map { sid ->
                async(workers) { bins.computeIfAbsent(sid) { joinSeries(cache.getValue(it), loadPoints) } }
            }.awaitAll()
        report.sentinels.map { positions(maps, Key(id, side, it), bins) }.also { layers[key] = it }
    }

    suspend fun drill(key: String?, pair: FilmPair? = null, cachedOnly: Boolean = false): Conditions {
        val report = key?.substringBefore("/")?.let { reports[it] }
            ?: throw RuleViolation("Load the scouting report first.")
        val row = report.rows.singleOrNull {
            "${report.team.id}/${it.map}/${it.side}/${it.ability}" == key.removeSuffix("/latest")
        } ?: throw RuleViolation("Choose an opening from the report.")
        val latest = key.endsWith("/latest")
        val selected = row.drill(report.team, latest)
        // Reuse the same scope and 5 m bins as the scouting panel. Never send review lists.
        val cached = layers[key.replace("/${row.ability}", "")]
        if (cached == null && pair != null) throw RuleViolation("Load the caster cells first.")
        if (cached == null && cachedOnly) return selected.copy(heatPending = true)
        val positions = cached ?: try {
            layers(report.team.id, row.map, row.side, latest)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A missing spatial supplement must not block the original frequency drill.
            return selected.copy(heatUnavailable = true)
        }
        val layer = positions.singleOrNull { it.ability == row.ability }
        val cells = layer?.cells ?: positions.flatMap { it.cells }
        val heat = cells.groupBy { it.x to it.y }.map { (xy, cellsAtSpot) ->
            Frequency(xy.first, xy.second, cellsAtSpot.sumOf { it.reviews.size })
        }
        val drill = selected.copy(heat = heat, heatLabel = if (layer == null) "Sentinel" else row.cue)
        if (pair == null) return drill
        if (layer == null) throw RuleViolation("Load the caster cells first.")
        val film = layer.validate(pair)
        fun marker(review: Review, cell: Cell) = Marker(cell.x, cell.y, report.rivals[review.series].orEmpty())
        val repeat = layer.cells.first()
        val exception = layer.cells.drop(1).first { film.exception in it.reviews }
        val brief = Brief(report.team.name, row.map, row.side, marker(film.repeat, repeat),
            marker(film.exception, exception), CastCounts(repeat.reviews.size, exception.reviews.size, layer.rate.hits))
        return drill.copy(film = film, brief = brief, exampleCall = "",
            situation = drill.situation + " ${layer.cells.first().reviews.size}/${layer.rate.hits} in the repeat cell.")
    }
}
