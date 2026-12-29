package callreceipt

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.security.SecureRandom
import java.util.HexFormat

@Serializable
data class Marker(val x: Int, val y: Int, val rival: String)

@Serializable
data class CastCounts(val repeat: Int, val exception: Int, val uses: Int)

@Serializable
enum class PracticeSpot { Repeat, Exception }

@Serializable
data class Brief(
    val team: String, val map: String, val side: String, val repeat: Marker, val exception: Marker,
    val counts: CastCounts? = null, val practiceSpot: PracticeSpot? = null
)

@Serializable
data class Invitations(val entry: String, val cover: String, val code: String)

@Serializable
data class SeatRequest(
    val token: String, val device: String, val action: String, val code: String? = null,
    val attempt: Int? = null, val revision: Int? = null, val answer: Answer? = null, val phase: String? = null
)

class SeatDenied : Exception()

private val random = SecureRandom()
private fun token() = HexFormat.of().formatHex(ByteArray(32).also(random::nextBytes))
private val deviceId = Regex("[a-f0-9]{64}")

// Read the existing occupancy bitmap once. Only the selected map goes to a claimed seat.
private val outlines by lazy {
    val script = Seats::class.java.getResource("/web/footprints.js")!!.readText()
    Json.parseToJsonElement(script.substringAfter("const footprints = ").trim().removeSuffix(";")).jsonObject
}
fun outline(map: String): JsonObject? = outlines[map]?.jsonObject

// All operations, including the first claim, run under the owning RoundStore monitor.
// Neither the credentials nor the shared rehearsal are serialized to local snapshots.
class Seats(val created: Long) {
    val invites = Invitations(token(), token(), (1..6).map { "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"[random.nextInt(32)] }.joinToString(""))
    private class Seat(var device: String? = null, var retryAt: Long = 0)
    private val seats = mapOf("A" to Seat(), "B" to Seat())
    var revisions = mutableMapOf("A" to 0, "B" to 0)
        private set

    fun resetAnswers() { revisions = mutableMapOf("A" to 0, "B" to 0) }
    fun expired(now: Long) = now - created >= 60 * 60 * 1000L
    fun role(token: String) = when (token) {
        invites.entry -> "A"
        invites.cover -> "B"
        else -> null
    }

    fun authorize(request: SeatRequest, now: Long): String {
        val role = role(request.token) ?: throw SeatDenied()
        val seat = seats.getValue(role)
        if (!deviceId.matches(request.device)) throw SeatDenied()
        if (seat.device == null && request.action == "join") {
            if (now < seat.retryAt) throw SeatDenied()
            if (request.code != invites.code) {
                seat.retryAt = now + 1500
                throw SeatDenied()
            }
            seat.device = request.device
        }
        if (seat.device != request.device) throw SeatDenied()
        return role
    }
}
