package callreceipt

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken.*

/** Only direct evidence. Never carry inventory forward or use cumulative damage. */
data class Sight(val team: String, val side: String, val event: OpEvent)

internal class Shooter {
    var id = ""
    var name = ""
    var x: Double? = null
    var y: Double? = null
    var operator = false

    fun position(p: JsonParser) {
        if (p.currentToken() != START_OBJECT) return
        p.fields {
            when {
                !p.currentToken().isNumeric -> p.skipChildren()
                it == "x" -> x = p.doubleValue
                it == "y" -> y = p.doubleValue
            }
        }
    }

    fun damage(p: JsonParser) {
        p.fields { scope ->
            if (scope != "game") p.skipChildren() else p.fields { field ->
                if (field != "damageDealtSources") p.skipChildren() else p.items {
                    var weapon = ""
                    var amount = 0
                    p.fields { key ->
                        when (key) {
                            "source" -> p.fields { if (it == "name") weapon = p.text else p.skipChildren() }
                            "damageAmount" -> amount = p.intValue
                            else -> p.skipChildren()
                        }
                    }
                    if (weapon == "operator" && amount > 0) operator = true
                }
            }
        }
    }

    fun inventory(p: JsonParser) {
        if (p.currentToken() != START_OBJECT) return
        p.fields { field ->
            if (field != "items") p.skipChildren() else p.items {
                var item = ""
                var quantity = 0
                var equipped = 0
                p.fields {
                    when (it) {
                        "id" -> item = p.text
                        "quantity" -> quantity = p.intValue
                        "equipped" -> equipped = p.intValue
                        else -> p.skipChildren()
                    }
                }
                if (item == "operator" && quantity > 0 && equipped > 0) operator = true
            }
        }
    }

    fun event(ref: Review, ms: Long) = OpEvent(id, name.ifBlank { id }, ref, ms, x, y)
}

// Earlier maps are repeated in full snapshots. Match by game ID before accepting any holder.
internal fun holders(p: JsonParser, game: String): List<Pair<String, Shooter>> {
    val result = mutableListOf<Pair<String, Shooter>>()
    if (p.currentToken() != START_OBJECT) return result
    p.fields { field ->
        if (field != "games") p.skipChildren() else p.items {
            var mapId = ""
            val candidates = mutableListOf<Pair<String, Shooter>>()
            p.fields { key ->
                when (key) {
                    "id" -> mapId = p.text
                    "teams" -> p.items {
                        var team = ""
                        val players = mutableListOf<Shooter>()
                        p.fields { k ->
                            when (k) {
                                "id" -> team = p.text
                                "players" -> p.items {
                                    val shooter = Shooter()
                                    var alive = false
                                    p.fields {
                                        when (it) {
                                            "id" -> shooter.id = p.text
                                            "name" -> shooter.name = p.text
                                            "alive" -> alive = p.booleanValue
                                            "position" -> shooter.position(p)
                                            "inventory" -> shooter.inventory(p)
                                            else -> p.skipChildren()
                                        }
                                    }
                                    if (alive && shooter.operator && shooter.id.isNotBlank()) players += shooter
                                }
                                else -> p.skipChildren()
                            }
                        }
                        players.forEach { candidates += team to it }
                    }
                    else -> p.skipChildren()
                }
            }
            if (mapId == game) result.addAll(candidates)
        }
    }
    return result
}

fun profileFor(maps: List<MapCount>, team: String, side: String): OpProfile {
    val selected = maps.filter { it.status == "True" && team in it.game.names && it.rounds(team, side) > 0 }
    val rounds = selected.groupBy { it.game.series }.mapValues { (_, group) -> group.sumOf { it.rounds(team, side) } }
    return operatorProfile(rounds, selected.flatMap { it.sights }
        .filter { it.team == team && it.side == side }.map { it.event })
}
