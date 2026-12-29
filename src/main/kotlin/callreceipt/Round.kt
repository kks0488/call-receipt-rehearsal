package callreceipt

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

@Serializable
data class Pin(val x: Double, val y: Double) {
    // Fractions of the oriented outline bounds, independent of device pixels and margins.
    val side get() = when {
        x < 1.0 / 3 -> "Left"
        x < 2.0 / 3 -> "Mid"
        else -> "Right"
    }
}

@Serializable
data class Placement(val entry: Pin?, val cover: Pin?, val coach: Pin?)

@Serializable
data class Frequency(val x: Int, val y: Int, val count: Int)

@Serializable
data class Answer(
    val route: String? = null, val signal: String? = null, val timing: String? = null, val pin: Pin? = null
)

@Serializable
data class Conditions(
    val id: String,
    val title: String,
    val situation: String,
    val cue: String,
    val triggers: List<String>,
    val exampleCall: String,
    val events: List<String>,
    val evidence: String = "Original simulated drill · CC0",
    val film: FilmPair? = null,
    val brief: Brief? = null,
    val arena: String = brief?.map ?: id.split('/').getOrNull(1) ?: "haven",
    val heat: List<Frequency> = emptyList(),
    val heatLabel: String? = null,
    val heatUnavailable: Boolean = false,
    val heatPending: Boolean = false
)

private val smokeDrill = Conditions(
    "smoke-entry-01", "Entry behind the smoke", "Smoke blocks the entry. Set a shared go cue.",
    "Smoke", listOf("When smoke appears", "After cover confirms"),
    "Hold until cover confirms, then move.",
    listOf("00:00 Hold at entry", "00:02 Smoke appears", "00:04 Cover can set")
)
private val hauntDrill = Conditions(
    "haunt-entry-01", "Entry after Haunt", "A defender opens with Fade’s Haunt. Practice a shared go cue.",
    "Haunt", listOf("When Haunt appears", "After cover confirms"),
    "Call Haunt, then hold. Move when cover confirms.",
    listOf("00:00 Hold at entry", "00:01 Haunt appears", "00:04 Cover can confirm contact")
)

@Serializable
data class Previous(
    val call: String, val differences: Int, val unknowns: Int, val grades: List<Grade>? = null,
    val entry: Pin? = null, val cover: Pin? = null
)

@Serializable
data class Intent(val entry: String? = null, val cover: String? = null, val pin: Pin? = null)

@Serializable
data class Grade(val role: String, val expected: String, val result: String)

@Serializable
data class SavedRound(
    val version: Int = 2,
    val attempt: Int = 1,
    val revision: Int = 0,
    val phase: String = "SETUP",
    val call: String = "Move after Haunt.",
    val a: Answer = Answer(),
    val b: Answer = Answer(),
    val lockedA: Boolean = false,
    val lockedB: Boolean = false,
    val previous: Previous? = null,
    val drill: Conditions? = null,
    val intent: Intent? = null,
    // Inferred only for pre-map snapshots. New attempts persist false even if
    // a previously opened player page still submits passage text.
    val legacyRoutes: Boolean = a.route != null || b.route != null
)

@Serializable
data class ReceiptRow(val field: String, val a: String, val b: String, val status: String)

@Serializable
data class View(
    val attempt: Int,
    val revision: Int,
    val phase: String,
    val call: String,
    val conditions: Conditions,
    val role: String?,
    val ownAnswer: Answer?,
    val lockedA: Boolean,
    val lockedB: Boolean,
    val receipt: List<ReceiptRow>?,
    val previous: Previous?,
    val grades: List<Grade>? = null,
    val invites: Invitations? = null,
    val canInvite: Boolean = false,
    val outline: kotlinx.serialization.json.JsonObject? = null,
    val placement: Placement? = null
)

@Serializable
data class Command(
    val attempt: Int,
    val revision: Int,
    val role: String? = null,
    val call: String? = null,
    val answer: Answer? = null,
    val selection: String? = null,
    val film: FilmPair? = null,
    val intent: Intent? = null,
    val practiceSpot: PracticeSpot? = null
)

class RuleViolation(message: String) : IllegalArgumentException(message)

/** The saved snapshot is never serialized to a client. Only View may leave the server. */
class RoundStore(private val file: Path? = null, private val clock: () -> Long = System::currentTimeMillis) {
    private var room: Seats? = null

    private var retired = false

    @Synchronized
    fun retire() {
        retired = true
        room = null
    }

    private fun expire() {
        if (room?.expired(clock()) == true) {
            room = null
            state = SavedRound(revision = state.revision + 1, drill = state.drill, call = state.call)
        }
    }

    @Synchronized
    fun owns(token: String): Boolean = room?.role(token) != null

    @Synchronized
    fun play(request: SeatRequest): View {
        expire()
        val seats = room ?: throw SeatDenied()
        val role = seats.authorize(request, clock())
        val entry = role == "A"
        val revision = seats.revisions.getValue(role)
        when (request.action) {
            "join", "poll" -> Unit
            "draft", "lock" -> {
                checkRule(state.phase == "REMOTE" && request.attempt == state.attempt &&
                    request.revision == revision && !(if (entry) state.lockedA else state.lockedB),
                    "This answer is sealed or the call changed.")
                val answer = validAnswer(request.answer ?: Answer())
                val lock = request.action == "lock"
                state = if (entry) state.copy(a = answer, lockedA = lock) else state.copy(b = answer, lockedB = lock)
                seats.revisions[role] = revision + 1
                if (lock) state = state.copy(revision = state.revision + 1,
                    phase = if (state.lockedA && state.lockedB) "LOCKED" else "REMOTE")
            }
            else -> throw SeatDenied()
        }
        val locked = if (entry) state.lockedA else state.lockedB
        // Never return the report summary, coach credentials, suggested call or other drafts.
        val playerView = view()
        val brief = playerView.conditions.brief
        val public = playerView.conditions.copy(id = "practice", situation = "", exampleCall = "", evidence = "Practice",
            brief = if (playerView.phase == "REVEALED") brief else brief?.copy(counts = null))
        if (room !== seats) throw SeatDenied()
        return playerView.copy(role = role, invites = null, conditions = public,
            outline = outline(public.arena),
            revision = seats.revisions.getValue(role),
            ownAnswer = if (locked) null else if (entry) state.a else state.b)
    }

    private val json = Json { encodeDefaults = true }
    private var state: SavedRound = if (file != null && Files.exists(file)) {
        json.decodeFromString<SavedRound>(Files.readString(file)).also {
            require(it.version in 2..3) { "Unsupported saved state; keep the file and migrate it explicitly." }
            require(it.phase in setOf("SETUP", "HANDOFF_A", "ANSWER_A", "HANDOFF_B", "ANSWER_B", "LOCKED", "REVEALED"))
        }
    } else SavedRound()

    private val conditions get() = state.drill ?: if (state.version == 1) smokeDrill else hauntDrill

    @Synchronized
    fun finishHeat(selection: Conditions, ready: Conditions) {
        // A later selection (even of the same opening) owns a different snapshot.
        if (retired || state.drill !== selection || !selection.heatPending) return
        val next = state.copy(drill = selection.copy(
            heat = ready.heat, heatLabel = ready.heatLabel, heatUnavailable = ready.heatUnavailable, heatPending = false
        ))
        // Wake both seat polls without invalidating the coach's in-progress retry.
        if (state.phase == "REVEALED") room?.revisions?.replaceAll { _, n -> n + 1 }
        state = next
        if (room == null) persist(next)
    }

    @Synchronized
    fun view(): View {
        checkRule(!retired, "The turn changed in another window. Check the current screen.")
        expire()
        val role = when (state.phase) {
            "ANSWER_A" -> "A"; "ANSWER_B" -> "B"; else -> null
        }
        return View(
            state.attempt, state.revision, state.phase, state.call,
            if (state.phase == "REVEALED") conditions else conditions.copy(
                heat = emptyList(), heatUnavailable = false, heatPending = false
            ), role,
            when (role) {
                "A" -> state.a; "B" -> state.b; else -> null
            },
            state.lockedA, state.lockedB,
            if (state.phase == "REVEALED") receipt() else null,
            if (state.phase == "REVEALED") state.previous else null,
            if (state.phase == "REVEALED") grade() else null, room?.invites,
            placement = if (state.phase == "REVEALED") Placement(state.a.pin, state.b.pin, state.intent?.pin) else null
        )
    }

    @Synchronized
    fun act(action: String, command: Command, selected: Conditions? = null): View {
        expire()
        checkRule(
            !retired && command.attempt == state.attempt && command.revision == state.revision,
            "The turn changed in another window. Check the current screen."
        )
        val spot = command.practiceSpot
        if (spot != null) checkRule(action in setOf("start", "invite") && conditions.brief != null && conditions.film != null,
            "Select one repeated round and one exception from this report.")
        val next = when (action) {
            "select" -> {
                checkRule(state.phase == "SETUP", "Finish this rehearsal first.")
                val drill = selected ?: throw RuleViolation("Choose a supported opening.")
                SavedRound(version = 3, drill = drill, call = drill.exampleCall)
            }

            "new" -> {
                checkRule(state.phase == "REVEALED", "Reveal both readbacks first.")
                SavedRound()
            }

            "end" -> {
                checkRule(room != null, "No active room.")
                SavedRound(drill = state.drill, call = state.call)
            }

            "start", "invite" -> {
                checkRule(state.phase == "SETUP", "This attempt has already started.")
                // Keep this scenario fixed across retries so only the call and targets change.
                val brief = conditions.brief
                val drill = if (brief == null) state.drill else conditions.copy(
                    brief = brief.copy(practiceSpot = spot ?: brief.practiceSpot ?: PracticeSpot.Repeat))
                state.copy(drill = drill, call = validCall(command.call), intent = validIntent(command.intent),
                    phase = if (action == "invite") "REMOTE" else "HANDOFF_A")
            }

            "enter" -> {
                checkRule(
                    state.phase == "HANDOFF_A" || state.phase == "HANDOFF_B",
                    "The screen is already with a player."
                )
                val role = if (state.phase == "HANDOFF_A") "A" else "B"
                checkRule(command.role == role, "Check whose turn it is.")
                state.copy(phase = "ANSWER_$role")
            }

            "draft", "lock" -> {
                checkRule(
                    state.phase == "ANSWER_A" || state.phase == "ANSWER_B",
                    "Answers cannot be changed at this step."
                )
                val role = if (state.phase == "ANSWER_A") "A" else "B"
                checkRule(command.role == role, "Only the current role can answer.")
                val answer = validAnswer(command.answer ?: Answer())
                if (role == "A") state.copy(
                    a = answer,
                    lockedA = action == "lock", phase = if (action == "lock") "HANDOFF_B" else state.phase
                )
                else state.copy(
                    b = answer,
                    lockedB = action == "lock", phase = if (action == "lock") "LOCKED" else state.phase
                )
            }

            "reveal" -> {
                checkRule(
                    state.phase == "LOCKED" && state.lockedA && state.lockedB,
                    "Both roles must lock before the reveal."
                )
                state.copy(phase = "REVEALED")
            }

            "retry" -> {
                checkRule(state.phase == "REVEALED", "Reveal the answers before revising the call.")
                val rows = receipt()
                SavedRound(
                    version = state.version,
                    drill = state.drill,
                    attempt = state.attempt + 1,
                    revision = state.revision,
                    call = validCall(command.call),
                    phase = if (room != null) "REMOTE" else "HANDOFF_A",
                    intent = validIntent(command.intent),
                    previous = Previous(
                        state.call,
                        rows.count { it.status == "DIFFERENT" },
                        rows.count { it.status == "UNKNOWN" }, grade(),
                        entry = state.a.pin, cover = state.b.pin
                    )
                )
            }

            else -> throw RuleViolation("Unknown action.")
        }.copy(revision = state.revision + 1)
        when (action) {
            "invite" -> room = Seats(clock())
            "end", "new" -> room = null
            "retry" -> room?.resetAnswers()
        }
        if (room == null) persist(next)
        state = next
        return view()
    }

    private fun validIntent(intent: Intent?): Intent? {
        if (intent == null) return null
        validAnswer(Answer(timing = intent.entry, pin = intent.pin))
        validAnswer(Answer(timing = intent.cover))
        return intent.takeIf { it.entry != null || it.cover != null || it.pin != null }
    }

    private fun grade(): List<Grade>? {
        val intent = state.intent ?: return null
        fun mark(role: String, expected: String?, answer: Answer): Grade? = expected?.let {
            Grade(
                role, it, when (answer.timing) {
                    null -> "UNKNOWN"
                    it -> "MATCH"
                    else -> "MISS"
                }
            )
        }
        return listOfNotNull(mark("Entry", intent.entry, state.a), mark("Cover", intent.cover, state.b)).ifEmpty { null }
    }

    private fun position(): ReceiptRow {
        val a = state.a
        val b = state.b
        if (a.route == null && b.route == null) return row("Where", a.pin?.side, b.pin?.side)
        // Preserve the text for older clients, but only old receipts can score it.
        val result = if (a.pin == null && b.pin == null) row("Route", a.route, b.route)
            else row("Where", a.pin?.side ?: a.route?.substringBefore(' '), b.pin?.side ?: b.route?.substringBefore(' '))
        return if (state.legacyRoutes) result else result.copy(status = "UNKNOWN")
    }

    private fun receipt(): List<ReceiptRow> = listOf(
        position(),
        row("Trigger", state.a.signal, state.b.signal),
        row("Go or hold", state.a.timing, state.b.timing)
    )

    private fun row(field: String, a: String?, b: String?) = ReceiptRow(
        field, a ?: "Unknown", b ?: "Unknown",
        if (a == null || b == null) "UNKNOWN" else if (a == b) "SAME" else "DIFFERENT"
    )

    private fun validCall(call: String?): String {
        val value = call?.trim().orEmpty()
        checkRule(value.isNotEmpty() && value.length <= 400, "Enter a call of 1 to 400 characters.")
        return value
    }

    private fun validAnswer(answer: Answer): Answer {
        checkRule(
            answer.route == null || answer.route in listOf("Left passage", "Right passage"),
            "Choose a route again."
        )
        answer.pin?.let {
            checkRule(it.x in 0.0..1.0 && it.y in 0.0..1.0 && answer.route == null, "Choose a spot on the map.")
        }
        checkRule(answer.signal == null || answer.signal in conditions.triggers, "Choose a trigger again.")
        checkRule(answer.timing == null || answer.timing in listOf("Go now", "Hold"), "Choose go or hold again.")
        return answer
    }

    private fun persist(next: SavedRound) {
        if (file == null) return
        Files.createDirectories(file.toAbsolutePath().parent)
        val temporary = file.resolveSibling(file.fileName.toString() + ".tmp")
        // The background job does not survive a restart or window eviction.
        val snapshot = if (next.drill?.heatPending == true)
            next.copy(drill = next.drill.copy(heatPending = false, heatUnavailable = true)) else next
        Files.writeString(temporary, json.encodeToString(snapshot))
        if (Files.exists(file)) Files.copy(
            file,
            file.resolveSibling(file.fileName.toString() + ".bak"),
            StandardCopyOption.REPLACE_EXISTING
        )
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun checkRule(condition: Boolean, message: String) {
        if (!condition) throw RuleViolation(message)
    }
}
