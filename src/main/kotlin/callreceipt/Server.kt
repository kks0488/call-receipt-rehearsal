package callreceipt

import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.Deferred
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Base64

class Windows(private val folder: Path? = null) {
    private val stores = LinkedHashMap<String, RoundStore>(16, 0.75f, true)
    private val format = Regex("[a-f0-9]{64}")
    @Synchronized
    fun forSeat(token: String) = stores.values.firstOrNull { it.owns(token) }

    @Synchronized
    fun touch(window: RoundStore) {
        // Access order changes on get, only after a successful player request.
        stores.entries.firstOrNull { it.value === window }?.key?.let { stores[it] }
    }

    @Synchronized
    fun get(id: String?): RoundStore? {
        if (id == null || !format.matches(id)) return null
        return stores.getOrPut(id) {
            if (stores.size >= 512) stores.remove(stores.keys.first())?.retire()
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
            RoundStore(folder?.resolve(java.util.HexFormat.of().formatHex(digest) + ".json"))
        }
    }
}

/** One judge account per process. Never retain the supplied header or log credentials. */
class JudgeGate private constructor(private val expected: ByteArray) {
    companion object {
        private fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())

        fun configured(user: String?, password: String?): JudgeGate? {
            if (user == null && password == null) return null
            require(!user.isNullOrBlank() && ':' !in user && !password.isNullOrBlank()) {
                "Set both JUDGE_USER and JUDGE_PASS. Usernames cannot contain a colon."
            }
            return JudgeGate(digest(Base64.getEncoder().encodeToString("$user:$password".toByteArray())))
        }
    }

    private var failures = 0
    private var lastFailure = 0L

    @Synchronized
    private fun penaltyMs(): Long {
        val now = System.nanoTime()
        if (now - lastFailure > 60_000_000_000L) failures = 0
        lastFailure = now
        failures = (failures + 1).coerceAtMost(5)
        return 250L shl (failures - 1)
    }

    suspend fun accepts(header: String?): Boolean {
        if (header == null) return false
        if (header.startsWith("Basic ", ignoreCase = true) &&
            MessageDigest.isEqual(expected, digest(header.substring(6)))) return true
        // Shared, bounded backoff. No client-controlled forwarding headers or blocking sleeps.
        delay(penaltyMs())
        return false
    }
}

// Time out the wait separately from the read. Even a blocking read that is slow
// to cancel must not keep a revealed map in the loading state.
internal suspend fun RoundStore.loadHeat(
    selection: Conditions, timeoutMs: Long = 120_000, read: suspend () -> Conditions
) = coroutineScope {
    val load = async {
        try {
            read()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    val ready = withTimeoutOrNull(timeoutMs) { load.await() }
    if (ready == null) load.cancel()
    finishHeat(selection, ready ?: selection.copy(heatPending = false, heatUnavailable = true))
}

fun Application.receiptModule(
    store: RoundStore? = null, windows: Windows = Windows(),
    externalOrigin: String? = null, judge: JudgeGate? = null,
    prewarm: Boolean = false, loadScouting: (() -> ScoutBook)? = null
) {
    install(ContentNegotiation) { json() }
    val lock = Mutex()
    var loaded: ScoutBook? = null
    suspend fun scouting(): ScoutBook? = lock.withLock {
        loaded ?: try {
            withContext(Dispatchers.IO) { loadScouting?.invoke() }.also { loaded = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    // A browser may switch teams or go to practice between short polls.
    // Work belongs to the application, never to the lifetime of a single request.
    val jobs = ConcurrentHashMap<String, Deferred<Report?>>()
    fun pending(book: ScoutBook, team: String) = jobs.computeIfAbsent(team) {
        async(Dispatchers.Default) {
            try {
                book.report(team)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }
    val previews = ConcurrentHashMap<String, String>()
    if (prewarm) launch(Dispatchers.Default) {
        val book = scouting() ?: return@launch
        val clock = java.lang.management.ManagementFactory.getRuntimeMXBean()
        for ((index, team) in listOf("55796", "55259").withIndex()) {
            try {
                val report = book.report(team)
                previews[team] = kotlinx.serialization.json.Json.encodeToString(report)
                println("Preview ${index + 1} report ready at ${clock.uptime} ms")
                book.prepare(team)
                println("Preview ${index + 1} panel ready at ${clock.uptime} ms")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A failed read isn't cached. Keep the next demo and manual retry available.
                log.warn("A preview could not be prepared. Retry from scouting.")
            }
        }
    }

    fun ApplicationCall.round() = store ?: windows.get(request.header("X-Rehearsal"))
    fun View.coach() = copy(canInvite = judge != null)
    suspend fun ApplicationCall.acceptWrite(): Boolean {
        val origin = request.header(HttpHeaders.Origin)
        val host = request.header(HttpHeaders.Host)
        val invalidOrigin = if (externalOrigin != null) origin != externalOrigin
            else origin != null && origin != "http://$host"
        if (request.header("X-Call-Receipt") != "1" ||
            request.contentType().withoutParameters() != ContentType.Application.Json || invalidOrigin) {
            respond(HttpStatusCode.Forbidden, mapOf("error" to "Try again from the rehearsal screen."))
            return false
        }
        if ((request.header(HttpHeaders.ContentLength)?.toLongOrNull() ?: 0) > 8192) {
            respond(HttpStatusCode.PayloadTooLarge)
            return false
        }
        return true
    }
    intercept(ApplicationCallPipeline.Plugins) {
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.response.header("X-Content-Type-Options", "nosniff")
        call.response.header("Referrer-Policy", "no-referrer")
        call.response.header(
            "Content-Security-Policy",
            "default-src 'self'; style-src 'self'; script-src 'self'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'"
        )
        if (call.request.httpMethod == HttpMethod.Get && call.request.uri == "/healthz") {
            call.respondText("", status = HttpStatusCode.OK)
            finish()
            return@intercept
        }
        // The empty join form and its assets contain no match data. The seat POST has
        // its own capability check. Never bypass Basic for an /api path or a variant URI.
        val player = judge != null && when (call.request.httpMethod) {
            HttpMethod.Get -> call.request.uri in setOf("/join", "/join.js", "/join.css")
            HttpMethod.Post -> call.request.uri == "/seat"
            else -> false
        }
        if (!player && judge != null && !judge.accepts(call.request.header(HttpHeaders.Authorization))) {
            call.response.header(HttpHeaders.WWWAuthenticate, "Basic realm=\"Call Receipt\", charset=\"UTF-8\"")
            call.respondText("", status = HttpStatusCode.Unauthorized)
            finish()
        }
    }
    routing {
        post("/seat") {
            if (judge == null) return@post call.respond(HttpStatusCode.NotFound)
            if (!call.acceptWrite()) return@post
            try {
                val request = call.receive<SeatRequest>()
                val window = store ?: windows.forSeat(request.token) ?: throw SeatDenied()
                val view = window.play(request)
                if (store == null) windows.touch(window)
                if (request.action == "poll" && request.attempt == view.attempt &&
                    request.revision == view.revision && request.phase == view.phase)
                    call.respond(HttpStatusCode.NoContent)
                else call.respond(view)
            } catch (_: SeatDenied) {
                call.respondText("", status = HttpStatusCode.Forbidden)
            } catch (e: RuleViolation) {
                call.respondText(e.message.orEmpty(), status = HttpStatusCode.Conflict)
            } catch (_: SerializationException) {
                call.respondText("", status = HttpStatusCode.BadRequest)
            } catch (_: io.ktor.server.plugins.BadRequestException) {
                call.respondText("", status = HttpStatusCode.BadRequest)
            }
        }
        get("/api/state") {
            val window = call.round() ?: return@get call.respond(HttpStatusCode.BadRequest)
            try {
                call.respond(window.view().coach())
            } catch (e: RuleViolation) {
                call.respond(HttpStatusCode.Conflict, mapOf("error" to e.message.orEmpty()))
            }
        }
        get("/api/operator") {
            try {
                val q = call.request.queryParameters
                require(q["scope"] in setOf("all", "latest"))
                call.respond(checkNotNull(scouting()).operators(q["team"].orEmpty(), q["map"].orEmpty(),
                    q["side"].orEmpty(), q["scope"] == "latest"))
            } catch (_: IllegalArgumentException) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Choose a team, map, side and scope."))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "Operator evidence unavailable."))
            }
        }
        get("/api/positions") {
            try {
                val q = call.request.queryParameters
                call.respond(checkNotNull(scouting()).layers(q["team"].orEmpty(), q["map"].orEmpty(),
                    q["side"].orEmpty(), q["scope"] == "latest"))
            } catch (_: IllegalArgumentException) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Choose a team, map and side."))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "Position data unavailable. Retry."))
            }
        }
        get("/api/progress") {
            val book = scouting() ?: return@get call.respond(HttpStatusCode.ServiceUnavailable)
            val team = call.request.queryParameters["team"].orEmpty()
            if (book.teams.none { it.id == team }) return@get call.respond(HttpStatusCode.NotFound)
            call.respond(book.progress(team))
        }
        get("/api/scouting") {
            val book = scouting()
            val team = call.request.queryParameters["team"]
            if (book == null) {
                call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "Scouting unavailable."))
            } else if (team == null) {
                call.respond(book.teams)
            } else if (book.teams.none { it.id == team }) {
                call.respond(HttpStatusCode.NotFound, mapOf("error" to "Unknown opponent."))
            } else {
                try {
                    if (book.progress(team).ready) {
                        jobs.remove(team)
                    } else if (call.request.queryParameters["poll"] == "1") {
                        val job = pending(book, team)
                        if (!job.isCompleted) return@get call.respond(HttpStatusCode.Accepted, book.progress(team))
                        jobs.remove(team, job)
                        checkNotNull(job.await())
                    }
                    val preview = previews[team]
                    if (preview != null) call.respondText(preview, ContentType.Application.Json)
                    else call.respond(book.report(team))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "Incomplete report. Try again."))
                }
            }
        }
        post("/api/{action}") {
            // JSON-only, custom header and no CORS permission block cross-origin form/fetch writes.
            if (!call.acceptWrite()) return@post
            try {
                val action = call.parameters["action"].orEmpty()
                if (action == "invite" && judge == null) return@post call.respond(HttpStatusCode.Forbidden)
                val command = call.receive<Command>()
                val window = call.round() ?: return@post call.respond(HttpStatusCode.BadRequest)
                val book = if (action == "select") scouting() else null
                val selected = book?.drill(command.selection, command.film, cachedOnly = true)
                val view = window.act(action, command, selected)
                // Only optional positions can wait. Validate the opening and any film
                // references before starting, then let the players answer immediately.
                if (selected?.heatPending == true) call.application.launch(Dispatchers.Default) {
                    window.loadHeat(selected) { book.drill(selected.id) }
                }
                call.respond(view.coach())
            } catch (e: RuleViolation) {
                call.respond(HttpStatusCode.Conflict, mapOf("error" to e.message.orEmpty()))
            } catch (_: SerializationException) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Check the input and try again."))
            } catch (_: io.ktor.server.plugins.BadRequestException) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Check the input and try again."))
            }
        }
        listOf("/join" to "join.html", "/join.js" to "join.js", "/join.css" to "style.css",
            "/" to "index.html", "/app.js" to "app.js", "/footprints.js" to "footprints.js", "/style.css" to "style.css").forEach { (url, name) ->
            get(url) {
                val text = object {}.javaClass.getResource("/web/$name")!!.readText()
                val type = when {
                    name.endsWith("css") -> ContentType.Text.CSS; name.endsWith("js") -> ContentType.Application.JavaScript; else -> ContentType.Text.Html
                }
                call.respondText(text, type)
            }
        }
    }
}

// Container build only. Load server and serializer classes on loopback with
// an empty schedule. The JVM archive contains class metadata, no match data.
private fun trainClasses() {
    val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
        receiptModule { ScoutBook(emptyList(), loadPoints = { emptySequence() }) { emptyList() } }
    }.start(wait = false)
    try {
        val port = kotlinx.coroutines.runBlocking { server.engine.resolvedConnectors().single().port }
        for (path in listOf("/", "/api/state", "/api/scouting")) {
            val conn = java.net.URI("http://127.0.0.1:$port$path").toURL().openConnection()
            conn.setRequestProperty("X-Rehearsal", "a".repeat(64))
            conn.inputStream.use { it.readBytes() }
        }
        // Initialize the HTTPS client classes without contacting any host.
        javax.net.ssl.SSLContext.getDefault().createSSLEngine().apply {
            useClientMode = true
            beginHandshake()
            closeOutbound()
        }
        val empty = summarize(Opponent("", "", 0), emptyList())
        kotlinx.serialization.json.Json.encodeToString(empty)
        Positions.serializer()
    } finally {
        server.stop(0, 1000)
    }
}

fun main(args: Array<String>) {
    if (args.singleOrNull() == "--train-classes") return trainClasses()
    val judge = JudgeGate.configured(System.getenv("JUDGE_USER"), System.getenv("JUDGE_PASS"))
    val port = System.getProperty("callreceipt.port", System.getenv("PORT") ?: "8080").toInt()
    val origin = System.getenv("PUBLIC_ORIGIN")?.trimEnd('/')
    if (origin != null) require(Regex("https://[a-zA-Z0-9.-]+(:[0-9]+)?").matches(origin))
    val host = System.getenv("BIND_HOST") ?: "127.0.0.1"
    val folder = if (origin == null) Path.of(System.getProperty("callreceipt.windows", ".local/windows")) else null
    println("Call Receipt listening on $host port $port")
    embeddedServer(CIO, host = host, port = port) {
        receiptModule(windows = Windows(folder), externalOrigin = origin, judge = judge, prewarm = true) {
            val source = Official()
            ScoutBook(source.games, openingCounts(source.games), source::refs, readSights = source::sights, loadPoints = source::supplement, read = source::read)
        }
    }.start(wait = true)
}
