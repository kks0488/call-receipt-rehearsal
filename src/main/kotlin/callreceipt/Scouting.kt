package callreceipt

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken.*
import org.apache.commons.compress.compressors.CompressorStreamFactory
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat

private const val REV = "af2355877299e99b27e247951415e6fb5a40fc82"
internal const val BASE = "https://raw.githubusercontent.com/cloud9esports/stl-hackathon-2026-grid-starter/$REV"
private const val INDEX_HASH = "702560c1c11be98f1dd89ab5baef50a0bd2a70330ff01fbdd2987cddcdb4fd27"
private const val LIMIT = 4 * 1024 * 1024

data class Game(
    val series: String, val session: Int, val id: String, val number: Int, val map: String,
    val names: Map<String, String>, val score: Int, val valid: Boolean, val date: String
)

data class Key(val team: String, val side: String, val cue: String)
data class Count(var hits: Int = 0, var first: Int = 0, var tied: Int = 0)
data class MapCount(
    val game: Game,
    val status: String,
    val counts: Map<Key, Count>,
    val casts: List<CastRef> = emptyList(),
    val sights: List<Sight> = emptyList()
) {
    fun rounds(team: String, side: String) = counts.getValue(Key(team, side, "-")).hits

}

/** Paths are derived only from identifiers in the verified official index. */
class Official {
    private fun verified(path: String, expected: String): ByteArray {
        val bytes = run {
            val conn = URI("$BASE/$path").toURL().openConnection() as HttpURLConnection
            conn.connectTimeout = 7000
            conn.readTimeout = 15000
            conn.instanceFollowRedirects = false
            try {
                check(conn.responseCode == 200)
                conn.inputStream.use { it.readNBytes(LIMIT + 1) }
            } catch (e: Exception) {
                conn.disconnect()
                throw e
            } // Closing a fully consumed response lets the next verified GET reuse TLS.
        }
        check(
            bytes.size <= LIMIT && HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)) == expected
        )
        return bytes
    }

    val games = verified("meta/" + listOf("games", "csv").joinToString("."), INDEX_HASH).decodeToString().lineSequence()
        .filter { it.startsWith("val,") }.map { line ->
            // Pinned VAL rows have 19 fields and no quoted fields. Reject another schema.
            val f = line.split(',')
            check(f.size == 19 && '"' !in line && f[7] == "True")
            Game(
                f[1], f[17].toInt(), f[2], f[3].toInt(), f[4], mapOf(f[9] to f[10], f[13] to f[14]),
                f[12].toInt() + f[16].toInt(), f[18] == "True", f[6]
            )
        }.toList()
    val bySeries = games.groupBy { it.series }.toSortedMap()
    private fun manifest(name: String): Map<String, String> {
        val lines = javaClass.getResourceAsStream("/$name-sha256.txt")!!.bufferedReader().use { it.readLines() }
        check(lines.size == bySeries.size)
        return bySeries.keys.zip(lines).toMap()
    }

    private val feeds = manifest("feed")
    private val supplements = manifest("supplement")

    private fun stream(folder: String, stem: String, hash: String): InputStream {
        val file = listOf(stem, "jsonl", "zst").joinToString(".")
        val bytes = verified("$folder/$file", hash)
        return CompressorStreamFactory().createCompressorInputStream(bytes.inputStream())
    }

    fun refs(game: Game, team: String, expected: Int): List<CastRef> {
        val stem = listOf("events", game.series, "grid").joinToString("_")
        return stream("val", stem, feeds.getValue(game.series)).use { openingRefs(it, game, team, expected) }
    }

    fun sights(game: Game, team: String, rounds: Int): List<Sight> {
        val stem = listOf("events", game.series, "grid").joinToString("_")
        return stream("val", stem, feeds.getValue(game.series)).use { defensiveSights(it, game, team, rounds) }
    }

    fun read(series: String): List<MapCount> {
        val stem = listOf("events", series, "grid").joinToString("_")
        return stream("val", stem, feeds.getValue(series)).use { countSeries(projected(it), bySeries.getValue(series)) }
    }

    fun supplement(series: String): Sequence<String> =
        stream("val-ability-supplements", series, supplements.getValue(series))
            .bufferedReader().use { it.readLines().asSequence() }
}

// Read short headers only, never the repeated histories in each envelope.
// This is a candidate list, not an alternative scoring rule. Use it only if
// its complete ordered digest matches the full reader on the pinned revision.
internal fun openingRefs(input: InputStream, game: Game, team: String, expected: Int): List<CastRef> {
    val refs = linkedMapOf<Pair<Int, String>, CastRef>()
    var round = 0
    var freeze: Instant? = null
    fun header(line: String) {
        val events = line.indexOf("\"events\":[")
        if (events < 0) return
        val kind = line.indexOf(",\"type\":\"", events)
        if (kind < 0) return
        when {
            line.startsWith("game-started-round\"", kind + 9) -> {
                round = 0
                freeze = null
                if (line.afterKey("\"id\":\"", kind) != game.id) return
                val first = line.indexOf("\"teams\":[{", kind)
                require(first >= 0)
                val firstTeam = line.afterKey("\"id\":\"", first)
                val firstDefends = line.afterKey("\"side\":\"", first) == "defender"
                if ((firstTeam == team) == firstDefends)
                    round = line.afterKey("\"id\":\"round-", kind).toInt()
            }
            round != 0 && line.startsWith("round-ended-freezetime\"", kind + 9) ->
                freeze = Instant.parse(line.afterKey("\"occurredAt\":\""))
            round != 0 && line.startsWith("game-ended-round\"", kind + 9) -> round = 0
            round != 0 && line.startsWith("player-used-ability\"", kind + 9) -> {
                val start = freeze ?: return
                if (line.afterKey("\"teamId\":\"", kind) != team) return
                val cue = line.afterKey("\"target\":{\"type\":\"ability\",\"id\":\"", kind)
                if (cue !in sentinel) return
                val time = Instant.parse(line.afterKey("\"occurredAt\":\""))
                if (time >= start && time <= start.plusSeconds(1))
                    refs.putIfAbsent(round to cue, CastRef(Key(team, "defender", cue), round, line.afterKey("\"id\":\"", events)))
            }
        }
    }
    scanHeaders(input) { line -> header(line); refs.size == expected }
    return refs.values.toList()
}

private fun String.afterKey(key: String, start: Int = 0): String {
    val from = indexOf(key, start)
    require(from >= 0)
    val end = indexOf('"', from + key.length)
    require(end >= 0)
    return substring(from + key.length, end)
}

// Only used with a verified input and a digest of BOTH complete profiles.
// Read the current map's freeze inventory and direct damage. The full reader
// remains authoritative for any missing, reordered or unfamiliar evidence.
internal fun defensiveSights(input: InputStream, game: Game, team: String, rounds: Int): List<Sight> {
    val result = mutableListOf<Sight>()
    var active: Opening? = null
    var remaining = rounds
    fun accept(line: String) {
        val kind = line.indexOf(",\"type\":\"", line.indexOf("\"events\":["))
        if (kind < 0) return
        val start = kind + 9
        if (line.startsWith("game-started-round\"", start)) {
            active = null
            if (line.afterKey("\"id\":\"", start) != game.id) return
            val first = line.indexOf("\"teams\":[{", start)
            require(first >= 0)
            if ((line.afterKey("\"id\":\"", first) == team) != (line.afterKey("\"side\":\"", first) == "defender")) return
            val n = line.afterKey("\"id\":\"round-", start).toInt()
            active = Opening(game.names.keys.associateWith { if (it == team) "defender" else "attacker" },
                Review(game.series, game.number, n))
            return
        }
        val round = active ?: return
        when {
            line.startsWith("game-ended-round\"", start) -> {
                result += round.sights
                active = null
                remaining--
            }
            line.startsWith("round-ended-freezetime\"", start) -> {
                round.start = Instant.parse(line.afterKey("\"occurredAt\":\""))
                round.sights.clear()
                val state = line.indexOf(",\"seriesState\":{")
                val map = line.indexOf("{\"id\":\"${game.id}\",\"statePath\":", state)
                val history = line.indexOf(",\"segments\":[", map)
                require(state >= 0 && map > state && history > map)
                val snapshot = line.substring(map, history)
                if ("\"operator\"" !in snapshot) return
                factory.createParser(("{\"games\":[" + snapshot + "}]}").toByteArray(Charsets.ISO_8859_1)).use { p ->
                    p.nextToken()
                    for ((id, holder) in holders(p, game.id)) if (id == team)
                        round.sights += Sight(team, "defender", holder.event(round.ref, -1))
                }
            }
            line.startsWith("player-damaged-player\"", start) && "\"operator\"" in line -> {
                val actor = Entity()
                val target = Entity()
                val type = "player-damaged-player"
                factory.createParser(project(line).toByteArray(Charsets.ISO_8859_1)).use { p ->
                    p.nextToken()
                    p.fields { field ->
                        if (field != "events") p.skipChildren() else p.items {
                            p.fields {
                                when (it) {
                                    "actor" -> actor.read(p, type)
                                    "target" -> target.read(p, type)
                                    else -> p.skipChildren()
                                }
                            }
                        }
                    }
                }
                if (actor.team == team) round.observe(type, Instant.parse(line.afterKey("\"occurredAt\":\"")), actor, target, "")
            }
        }
    }
    scanHeaders(input, { header ->
        active != null && (header.contains("\"type\":\"round-ended-freezetime\"") ||
            header.contains("\"type\":\"player-damaged-player\""))
    }) { line -> accept(line); remaining == 0 }
    return result
}

// Keep a small prefix of each line unless the selected round needs its payload.
private fun scanHeaders(input: InputStream, keep: (String) -> Boolean = { false }, visit: (String) -> Boolean) {
    val bytes = ByteArray(256 * 1024)
    val head = ByteArray(1536)
    val payload = java.io.ByteArrayOutputStream()
    var full = false
    var size = 0
    fun line() = if (full) payload.toString(Charsets.ISO_8859_1) else String(head, 0, size, Charsets.ISO_8859_1)
    while (true) {
        val n = input.read(bytes)
        if (n < 0) break
        var pos = 0
        while (pos < n) {
            val end = lineEnd(bytes, pos, n)
            val take = minOf(end - pos, head.size - size)
            if (take > 0) {
                bytes.copyInto(head, size, pos, pos + take)
                size += take
                if (size == head.size && keep(line())) {
                    full = true
                    payload.write(head)
                }
            }
            if (full) {
                require(payload.size() + end - pos - take <= LIMIT)
                payload.write(bytes, pos + take, end - pos - take)
            }
            if (end == n) break
            if (visit(line())) return
            full = false
            payload.reset()
            size = 0
            pos = end + 1
        }
    }
    if (size > 0) visit(line())
}

private val words = java.lang.invoke.MethodHandles.byteArrayViewVarHandle(
    LongArray::class.java, java.nio.ByteOrder.LITTLE_ENDIAN
)

internal fun lineEnd(bytes: ByteArray, start: Int, limit: Int): Int {
    var i = start
    while (i <= limit - 8) {
        val word = (words.get(bytes, i) as Long) xor 0x0a0a0a0a0a0a0a0aL
        // The lowest zero byte marks the first LF, even if a borrow
        // also sets a bit on a later byte.
        val match = (word - 0x0101010101010101L) and word.inv() and 0x8080808080808080UL.toLong()
        if (match != 0L) return i + match.countTrailingZeroBits() / 8
        i += 8
    }
    while (i < limit && bytes[i] != 10.toByte()) i++
    return i
}

private val factory = JsonFactory()

internal inline fun JsonParser.fields(block: (String) -> Unit) {
    check(currentToken() == START_OBJECT)
    while (nextToken() != END_OBJECT) {
        val key = checkNotNull(currentName())
        nextToken()
        block(key)
    }
}

internal inline fun JsonParser.items(block: () -> Unit) {
    check(currentToken() == START_ARRAY)
    while (nextToken() != END_ARRAY) block()
}

// Read only the fields needed for the event. Full series snapshots can be megabytes each.
private class Entity {
    var id = ""
    var team = ""
    val shooter = Shooter()
    var number = 0
    var finished = false
    var score = 0
    val sides = mutableMapOf<String, String>()
    val segments = mutableSetOf<Int>()
    fun read(p: JsonParser, kind: String) {
        if (p.currentToken() == VALUE_NULL) return
        p.fields { field ->
            when (field) {
                "id" -> id = p.text
                "stateDelta" -> if (kind == "player-damaged-player") shooter.damage(p) else p.skipChildren()
                "state" -> p.fields { k ->
                    when (k) {
                        "teamId" -> team = p.text
                        "name" -> shooter.name = p.text
                        "game" -> if (kind == "player-damaged-player") p.fields {
                            if (it == "position") shooter.position(p) else p.skipChildren()
                        } else p.skipChildren()
                        "sequenceNumber" -> number = p.intValue
                        "finished" -> finished = p.booleanValue
                        "teams" -> if (kind == "series-ended-game") p.items {
                            p.fields { if (it == "score") score += p.intValue else p.skipChildren() }
                        } else if (kind == "game-started-round") p.items {
                            var key = ""
                            var side = ""
                            p.fields {
                                when (it) {
                                    "id" -> key = p.text
                                    "side" -> side = p.text
                                    else -> p.skipChildren()
                                }
                            }
                            sides[key] = side
                        } else p.skipChildren()

                        "segments" -> if (kind == "series-ended-game") p.items {
                            var n = 0
                            var complete = false
                            p.fields {
                                when (it) {
                                    "sequenceNumber" -> n = p.intValue
                                    "finished" -> complete = p.booleanValue
                                    else -> p.skipChildren()
                                }
                            }
                            if (complete) segments.add(n)
                        } else p.skipChildren()

                        else -> p.skipChildren()
                    }
                }

                else -> p.skipChildren()
            }
        }
    }
}

private class Opening(val sides: Map<String, String>, val ref: Review) {
    val sights = mutableListOf<Sight>()
    var ended = false
    var start: Instant? = null
    var first: Instant = Instant.MAX
    var killer = ""
    var tie = false
    val casts = mutableMapOf<Key, Pair<Instant, String>>()

    fun observe(kind: String, at: Instant, actor: Entity, target: Entity, event: String) {
        val freeze = start ?: return
        if (at < freeze) return
        if (kind == "player-damaged-player" && actor.shooter.operator && actor.id.isNotBlank() &&
            actor.team in sides && target.team in sides && actor.team != target.team && at < freeze.plusSeconds(40)) {
            actor.shooter.id = actor.id
            val ms = java.time.Duration.between(freeze, at).toMillis()
            sights += Sight(actor.team, sides.getValue(actor.team), actor.shooter.event(ref, ms))
        } else if (kind == "player-used-ability" && at <= freeze.plusSeconds(1)) {
            val key = Key(actor.team, sides.getValue(actor.team), target.id)
            if (at < (casts[key]?.first ?: Instant.MAX)) casts[key] = at to event
        } else if (kind == "player-killed-player" && actor.team != target.team) {
            check(actor.team in sides && target.team in sides)
            if (at == first) tie = true
            if (at < first) {
                first = at
                killer = actor.team
                tie = false
            }
        }
    }
}

private class MapReader(val game: Game) {
    val rounds = mutableMapOf<Int, Opening>()
    var active: Opening? = null
    fun finish(target: Entity): MapCount {
        check(target.id == game.id && target.finished)
        val counts = mutableMapOf<Key, Count>()
        for (team in game.names.keys) for (side in listOf("attacker", "defender"))
            counts[Key(team, side, "-")] = Count()
        val complete = rounds.filter { (n, r) -> n in target.segments && r.ended && r.start != null }
        val refs = mutableListOf<CastRef>()
        for ((number, r) in complete) {
            r.sides.forEach { (team, side) -> counts.getValue(Key(team, side, "-")).hits++ }
            if (r.first == Instant.MAX) continue
            for ((key, cast) in r.casts) if (cast.first < r.first) {
                if (key.cue in sentinel) refs += CastRef(key, number, cast.second)
                val c = counts.getOrPut(key) { Count() }
                c.hits++
                if (r.tie) c.tied++ else if (r.killer == key.team) c.first++
            }
        }
        val status = when {
            !game.valid -> "False"
            target.score != game.score || complete.size != game.score || target.segments.size != game.score -> "Mismatch"
            else -> "True"
        }
        return MapCount(game, status, counts, refs, complete.values.flatMap { it.sights })
    }
}

private val wanted = setOf(
    "grid-ended-feed", "series-started-game", "series-ended-game",
    "game-started-round", "game-!started-round", "game-ended-round", "round-ended-freezetime",
    "player-used-ability", "player-killed-player", "player-damaged-player"
)

// Only applied AFTER the pinned file digest matches. Keep each envelope for the
// order/session checks. Skip repeated historical snapshots in this revision's
// compact JSONL layout. Unrecognized shapes go through the full reader.
private fun project(line: String): String {
    val events = line.indexOf("\"events\":[")
    if (events < 0) return line
    val first = line.indexOf(",\"includesFullState\":", events)
    if (first < 0) return line
    val type = line.indexOf(",\"type\":\"", first) + 9
    if (type < 9) return line
    val kind = line.substring(type, line.indexOf('"', type))
    val second = line.indexOf(",\"includesFullState\":", type)
    // A clock update after a freeze or plant has no scouting fields.
    if (second >= 0 && (!line.startsWith(",\"type\":\"game-set-gameClock\"", line.indexOf(",\"type\":", second)) ||
                line.indexOf(",\"includesFullState\":", second + 1) >= 0)) return line
    if (kind !in wanted || kind == "player-damaged-player" && !line.contains("\"operator\""))
        return line.substring(0, events) + "\"events\":[]}"
    val target = line.indexOf(",\"target\":{\"type\":", type)
    val delta = line.indexOf(",\"seriesStateDelta\":", type)
    if (target < type || delta <= target) return line
    val end = "}]}"
    return when (kind) {
        "game-ended-round" -> {
            val actor = line.indexOf(",\"actor\":", type)
            if (actor in type until target) line.substring(0, actor) + line.substring(target, delta) + end else line
        }
        "game-started-round" -> {
            val state = line.indexOf(",\"state\":{", type)
            val history = line.indexOf(",\"segments\":[", state)
            if (state > type && history in state until target)
                line.substring(0, history) + "}}" + line.substring(target, delta) + end else line
        }
        "round-ended-freezetime" -> {
            // Keep each game's ID and both complete teams, including inventory.
            // No previous round or clock state is needed to identify holders.
            val snapshot = line.indexOf(",\"seriesState\":{", delta)
            val games = line.indexOf(",\"games\":[", snapshot)
            if (snapshot < delta || games < snapshot) return line
            val out = StringBuilder().append(line, 0, target).append(",\"seriesState\":{\"games\":[")
            var map = line.indexOf(",\"map\":{", games)
            if (map < 0) return line
            while (map >= 0) {
                val path = line.lastIndexOf(",\"statePath\":", map)
                val start = line.lastIndexOf("{\"id\":", path)
                val history = line.indexOf(",\"segments\":[", map)
                if (start < games || history < map) return line
                out.append(line, start, history).append('}')
                map = line.indexOf(",\"map\":{", history)
                if (map >= 0) out.append(',')
            }
            out.append("]}").append(end).toString()
        }
        "player-used-ability", "player-killed-player", "player-damaged-player" -> line.substring(0, delta) + end
        else -> line
    }
}

// ISO-8859-1 gives one character per byte, so untouched UTF-8 survives verbatim.
// Batch many envelopes per read and never hold a whole uncompressed series.
private fun projected(input: InputStream): InputStream {
    val blocks = sequence {
        val bytes = ByteArray(256 * 1024)
        val tail = StringBuilder()
        val batch = StringBuilder()
        while (true) {
            val n = input.read(bytes)
            if (n < 0) break
            val chunk = String(bytes, 0, n, Charsets.ISO_8859_1)
            var pos = 0
            while (true) {
                val stop = chunk.indexOf('\n', pos)
                if (stop < 0) break
                val line = if (tail.isEmpty()) chunk.substring(pos, stop)
                    else tail.append(chunk, pos, stop).toString().also { tail.setLength(0) }
                batch.append(project(line)).append('\n')
                pos = stop + 1
            }
            tail.append(chunk, pos, n)
            if (batch.isNotEmpty()) {
                yield(batch.toString().byteInputStream(Charsets.ISO_8859_1))
                batch.setLength(0)
            }
        }
        if (tail.isNotEmpty()) yield(project(tail.toString()).byteInputStream(Charsets.ISO_8859_1))
    }.iterator()
    return java.io.SequenceInputStream(object : java.util.Enumeration<InputStream> {
        override fun hasMoreElements() = blocks.hasNext()
        override fun nextElement() = blocks.next()
    })
}

fun countSeries(input: InputStream, games: List<Game>): List<MapCount> {
    val series = games.first().series
    val pending = games.associateBy { it.session to it.id }.toMutableMap()
    val output = mutableListOf<MapCount>()
    var session = 0
    var sequence = 0
    var ended = true
    var current: MapReader? = null
    factory.createParser(input).use { p ->
        while (p.nextToken() != null) {
            if (ended) {
                session++; sequence = 0; ended = false
            }
            sequence++
            var timestamp = ""
            var sid = ""
            var seq = 0
            p.fields { field ->
                when (field) {
                    "seriesId" -> sid = p.text
                    "sequenceNumber" -> seq = p.intValue
                    "occurredAt" -> timestamp = p.text
                    "events" -> p.items {
                        var kind = ""
                        var event = ""
                        var inventory = emptyList<Pair<String, Shooter>>()
                        val actor = Entity()
                        val target = Entity()
                        p.fields { k ->
                            when {
                                k == "id" -> event = p.text
                                k == "type" -> kind = p.text
                                kind !in wanted -> p.skipChildren()
                                k == "actor" && kind in listOf(
                                    "game-started-round",
                                    "round-ended-freezetime",
                                    "player-used-ability",
                                    "player-damaged-player",
                                    "player-killed-player"
                                ) -> actor.read(p, kind)

                                k == "seriesState" && kind == "round-ended-freezetime" ->
                                    inventory = holders(p, current?.game?.id.orEmpty())
                                k == "target" && kind != "round-ended-freezetime" -> target.read(p, kind)
                                else -> p.skipChildren()
                            }
                        }
                        when (kind) {
                            "grid-ended-feed" -> {
                                check(current == null); ended = true
                            }

                            "series-started-game" -> current = pending[session to target.id]?.let(::MapReader)
                            else -> current?.let { m ->
                                when (kind) {
                                    "game-started-round" -> {
                                        check(
                                            actor.id == m.game.id && actor.sides.keys == m.game.names.keys &&
                                                    actor.sides.values.toSet() == setOf("attacker", "defender")
                                        )
                                        m.active = Opening(actor.sides, Review(series, m.game.number, target.number)).also { m.rounds[target.number] = it }
                                    }

                                    "game-!started-round" -> {
                                        m.rounds.remove(target.number); m.active = null
                                    }

                                    "round-ended-freezetime" -> m.active?.let {
                                        check(it === m.rounds[actor.number])
                                        it.start = Instant.parse(timestamp)
                                        it.sights.clear()
                                        for ((team, player) in inventory) if (team in it.sides)
                                            it.sights += Sight(team, it.sides.getValue(team), player.event(it.ref, -1))
                                    }

                                    "player-used-ability", "player-killed-player", "player-damaged-player" ->
                                        m.active?.observe(kind, Instant.parse(timestamp), actor, target, event)

                                    "game-ended-round" -> {
                                        m.rounds.getValue(target.number).ended = true
                                        m.active = null
                                    }

                                    "series-ended-game" -> {
                                        output += m.finish(target)
                                        pending.remove(session to target.id)
                                        current = null
                                    }
                                }
                            }
                        }
                    }

                    else -> p.skipChildren()
                }
            }
            check(sid == series && seq == sequence) { "Feed order or series mismatch" }
        }
    }
    check(ended && pending.isEmpty()) { "Incomplete GRID series" }
    return output
}
