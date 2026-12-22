package com.pomocard

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pomocard.ai.AiClient
import com.pomocard.ai.AiTarget
import com.pomocard.ai.Asking
import com.pomocard.ai.CardJobs
import com.pomocard.ai.JobMemory
import com.pomocard.ai.KeyRing
import com.pomocard.ai.NoKeysLeft
import com.pomocard.ai.RequestRefused
import com.pomocard.ai.SecretBox
import com.pomocard.data.AiService
import com.pomocard.data.ApiKey
import com.pomocard.data.CardType
import com.pomocard.data.DeckRepository
import com.pomocard.data.Difficulty
import com.pomocard.data.JobStatus
import com.pomocard.data.KeyStatus
import com.pomocard.data.PomocardDb
import com.pomocard.ui.KeyEditorViewModel
import com.pomocard.ui.KeyForm
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Runs every row of the key switching table in plan.md against a fake AI server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AiTest {
    private object Backwards : SecretBox {
        override fun lock(text: String) = text.reversed()
        override fun unlock(locked: String) = locked.takeIf { it != "broken" }?.reversed()
    }

    private val server = MockWebServer()
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), PomocardDb::class.java)
        .allowMainThreadQueries().build()
    private val dao = db.aiDao()
    private var time = Instant.parse("2026-03-01T13:00:00Z").toEpochMilli()
    private val ring = KeyRing(dao, Backwards, AiClient(now = { time }), { time }, retryDelayMs = 0)
    private val decks = DeckRepository(db.dao())
    private val jobs = CardJobs(db, ring, decks, atOnce = 1) { time }

    @Before
    fun start() = server.start()

    @After
    fun stop() {
        server.close()
        db.close()
    }

    private fun addKeys(vararg services: AiService) = runBlocking {
        services.forEachIndexed { i, service ->
            dao.saveKey(ApiKey("k$i", service, "Key $i", server.url("/$i/").toString(), "model-$i", Backwards.lock("secret-$i"), i))
        }
    }

    private fun reply(code: Int, body: String, vararg headers: String) =
        server.enqueue(MockResponse(code, headersOf(*headers), body))

    private fun answer(text: String) = reply(
        200, JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", text)))).toString(),
    )

    private fun ask(memory: JobMemory = JobMemory()) = runBlocking { ring.ask("system", "user", memory) }
    private fun nextAt() = assertThrows(NoKeysLeft::class.java) { ask() }.nextAt
    private fun key(index: Int) = runBlocking { dao.keys()[index] }
    private fun error(message: String, code: String = "") =
        JSONObject().put("error", JSONObject().put("message", message).put("code", code)).toString()

    @Test
    fun `sends the key and model in OpenAI format`() {
        addKeys(AiService.Gemini)
        answer("hi")
        assertEquals("hi", ask())
        val request = server.takeRequest()
        assertEquals("/0/chat/completions", request.url.encodedPath)
        assertEquals("Bearer secret-0", request.headers["Authorization"])
        assertEquals("model-0", JSONObject(request.body!!.utf8()).getString("model"))
    }

    @Test
    fun `talks to Claude in its own format`() {
        addKeys(AiService.Claude)
        reply(200, """{"content":[{"type":"thinking","thinking":"hm"},{"type":"text","text":"hi"}]}""")
        assertEquals("hi", ask())
        val request = server.takeRequest()
        assertEquals("/0/messages", request.url.encodedPath)
        assertEquals("secret-0", request.headers["x-api-key"])
        assertNull(request.headers["Authorization"])
        assertEquals("system", JSONObject(request.body!!.utf8()).getString("system"))
    }

    @Test
    fun `429 rests the key as long as the service says and uses the next`() {
        addKeys(AiService.Gemini, AiService.OpenRouter)
        reply(429, error("slow down"), "Retry-After", "90")
        answer("from second")
        assertEquals("from second", ask())
        assertEquals(KeyStatus.Resting, key(0).status)
        assertEquals(time + 90_000, key(0).restingUntil)

        time += 91_000
        answer("first again")
        assertEquals("first again", ask())
        assertEquals(KeyStatus.Ready, key(0).status)
        assertEquals(0, key(0).strikes)
    }

    @Test
    fun `429 without a time doubles the rest up to an hour`() {
        addKeys(AiService.Nvidia)
        val rests = List(8) {
            reply(429, error("slow down"))
            val next = nextAt()!!
            val rest = next - time
            time = next
            rest / 60_000
        }
        assertEquals(listOf(1L, 2, 4, 8, 16, 32, 60, 60), rests)
    }

    @Test
    fun `other hints about when to come back are used`() {
        addKeys(AiService.OpenRouter)
        reply(429, error("free limit"), "X-RateLimit-Reset", "${time + 5_000}")
        assertEquals(time + 5_000, nextAt())
        time += 6_000
        reply(429, """[{"error":{"code":429,"message":"quota","details":[{"retryDelay":"34s"}]}}]""")
        assertEquals(time + 34_000, nextAt())
        time += 35_000
        reply(429, """[{"error":{"message":"quota","details":[{"quotaId":"RequestsPerDayPerProject"},{"retryDelay":"3s"}]}}]""")
        assertEquals(Instant.parse("2026-03-02T08:00:00Z").toEpochMilli(), nextAt())
    }

    @Test
    fun `credit, key, access and model problems each get their own status`() {
        addKeys(AiService.OpenRouter, AiService.OpenAi, AiService.OpenAi, AiService.Gemini, AiService.Claude, AiService.Nvidia, AiService.Custom)
        reply(402, error("Insufficient credits"))
        reply(429, error("You exceeded your quota", "insufficient_quota"))
        reply(401, error("Incorrect key"))
        reply(400, """[{"error":{"code":400,"message":"API key not valid. Please pass a valid API key."}}]""")
        reply(400, """{"type":"error","error":{"type":"invalid_request_error","message":"Your credit balance is too low"}}""")
        reply(404, error("No such model"))
        answer("last one works")
        assertEquals("last one works", ask())
        assertEquals(
            listOf(
                KeyStatus.OutOfCredit, KeyStatus.OutOfCredit, KeyStatus.Invalid, KeyStatus.Invalid,
                KeyStatus.OutOfCredit, KeyStatus.PickModel, KeyStatus.Ready,
            ),
            List(7) { key(it).status },
        )
    }

    @Test
    fun `403 skips the key for this job only`() {
        addKeys(AiService.OpenAi, AiService.Gemini)
        val memory = JobMemory()
        reply(403, error("Not allowed in your country"))
        answer("a")
        answer("b")
        ask(memory)
        ask(memory)
        assertEquals("Not allowed in your country", key(0).note)
        answer("fresh job")
        ask()
        assertEquals(listOf("/0/", "/1/", "/1/", "/0/"), List(4) { server.takeRequest().url.encodedPath.take(3) })
    }

    @Test
    fun `a service that is down is tried twice, then the next key is used`() {
        addKeys(AiService.OpenAi, AiService.Gemini)
        reply(503, "<html>oops</html>")
        reply(200, "not json")
        answer("ok")
        assertEquals("ok", ask())
        assertEquals(KeyStatus.Resting, key(0).status)
        server.close()
        assertEquals(time + 60_000, nextAt())
    }

    @Test
    fun `the screen can see which key is being asked, and that it is a second try`() {
        addKeys(AiService.Gemini)
        val seen = mutableListOf<Asking?>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += ring.asking.value
                return MockResponse(503)
            }
        }
        assertThrows(NoKeysLeft::class.java) { ask() }
        assertEquals(listOf(Asking("Key 0", time), Asking("Key 0", time, secondTry = true)), seen)
        assertNull(ring.asking.value)
    }

    @Test
    fun `a request two services refuse stops the job`() {
        addKeys(AiService.OpenAi, AiService.Gemini, AiService.Claude)
        repeat(5) { reply(400, error("bad request")) }
        assertThrows(RequestRefused::class.java) { ask() }
        assertEquals("each is also asked without the thinking setting", 4, server.requestCount)
        assertEquals(KeyStatus.Ready, key(0).status)
    }

    @Test
    fun `an error inside a success reply is still an error`() {
        addKeys(AiService.OpenRouter, AiService.Gemini)
        reply(200, """{"error":{"code":402,"message":"no credits"}}""")
        answer("ok")
        assertEquals("ok", ask())
        assertEquals(KeyStatus.OutOfCredit, key(0).status)
    }

    @Test
    fun `keys that are off or cannot be unlocked are never sent`() {
        addKeys(AiService.OpenAi, AiService.Gemini)
        runBlocking {
            dao.saveKey(key(0).copy(enabled = false))
            dao.saveKey(key(1).copy(secret = "broken"))
        }
        assertNull(nextAt())
        assertEquals(0, server.requestCount)
        assertEquals(KeyStatus.Invalid, key(1).status)
    }

    @Test
    fun `keys do not follow redirects and never appear in text`() {
        addKeys(AiService.OpenAi)
        reply(302, "", "Location", server.url("/elsewhere").toString())
        assertThrows(RequestRefused::class.java) { ask() }
        assertEquals(1, server.requestCount)
        assertFalse("secret" in AiTarget(AiService.OpenAi, "x", "secret-0").toString())
    }

    @Test
    fun `models that can't write cards are left out`() = runBlocking {
        val good = listOf("gpt-6-luna", "openai/gpt-6-sol-pro", "nvidia/nemotron-3-nano-omni-30b", "gemini-3.5-flash-lite", "claude-haiku-5-5")
        val bad = listOf("gemini-3.8-flash:batch", "gemini-4-live", "gemini-omni-1.2-flash", "gemini-decision-2", "gpt-6-sol-pro", "gpt-5.1-codex-mini", "gpt-3.5-turbo-instruct", "nvidia/nvclip")
        reply(200, JSONObject().put("data", JSONArray((good + bad).map { JSONObject().put("id", it) })).toString())
        assertEquals(good, AiClient().models(AiTarget(AiService.OpenAi, server.url("/").toString(), "s")))
    }

    @Test
    fun `a model the key can't use is taken off the list, and the next one is recommended`() {
        val toServer = OkHttpClient.Builder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url(server.url(chain.request().url.encodedPath)).build())
        }.build()
        val vm = KeyEditorViewModel(dao, Backwards, AiClient(toServer), null)
        fun waitFor(check: (KeyForm) -> Boolean): KeyForm {
            repeat(500) {
                shadowOf(Looper.getMainLooper()).idle()
                if (vm.form.value.busy == null && check(vm.form.value)) return vm.form.value
                Thread.sleep(10)
            }
            throw AssertionError("The form stayed at ${vm.form.value.problem}")
        }
        val list = """{"data":[{"id":"models/gemini-3.5-flash-lite"},{"id":"models/gemini-helium"}]}"""
        vm.edit { it.copy(secret = "secret") }
        reply(200, list)
        vm.findModels()
        assertEquals("gemini-3.5-flash-lite", waitFor { it.models != null }.recommended)

        vm.edit { it.copy(model = "gemini-3.5-flash-lite", models = null) }
        reply(404, error("This model is no longer available to new users."))
        reply(200, list)
        var saved = false
        vm.testAndSave { saved = true }
        val form = waitFor { it.models != null }
        assertEquals("", form.model)
        assertEquals(listOf("gemini-helium"), form.models)
        assertEquals("gemini-helium", form.recommended)
        assertTrue("no longer available" in form.problem!!)

        vm.edit { it.copy(model = "gemini-helium", models = null) }
        answer("OK")
        vm.testAndSave { saved = true }
        waitFor { saved }
        assertEquals("gemini-helium", key(0).model)
    }

    @Test
    fun `the newest light model is recommended and listed first`() {
        fun best(service: AiService, vararg models: String) = service.recommended(models.toList())
        assertEquals("gemini-3.5-flash-lite", best(AiService.Gemini, "gemini-4-carbon", "gemini-helium", "gemini-3.8-flash", "gemini-2.5-flash-lite", "gemini-3.5-flash-lite", "gemini-4-flash-lite-preview", "gemini-flash-lite-latest"))
        assertEquals("gemini-helium", best(AiService.Gemini, "gemini-4-carbon", "gemini-helium", "gemini-3.8-flash"))
        assertEquals("gpt-6-luna", best(AiService.OpenAi, "gpt-6.3-astra", "gpt-6-luna", "gpt-6-luna-2026-09-22", "gpt-6-luna-pro", "gpt-5.4-mini"))
        assertEquals("gpt-5.10-mini", best(AiService.OpenAi, "gpt-5.10-mini", "gpt-5.9-mini", "gpt-5-mini"))
        assertEquals("claude-haiku-5-5", best(AiService.Claude, "claude-opus-5-6", "claude-haiku-4-5-20251001", "claude-haiku-5-5", "claude-sonnet-5-6"))
        assertEquals("nvidia/nemotron-3.5-super-vl:free", best(AiService.OpenRouter, "z-ai/glm-5.3:free", "google/gemma-4-31b-it:free", "nvidia/nemotron-3.5-super-vl:free", "openai/gpt-6-luna"))
        assertEquals("nvidia/nemotron-3.5-lightning-30b-a3b", best(AiService.Nvidia, "nvidia/nemotron-3.5-decision-8b", "nvidia/nemotron-3.5-lightning-30b-a3b", "z-ai/glm-5.3-flash"))
        assertNull("gemini is not a mini", best(AiService.Custom, "gemini-4-carbon", "minimax-m3"))

        val form = KeyForm(AiService.OpenAi, models = listOf("gpt-6.3-astra", "gpt-6-luna", "gpt-5.4-mini"))
        assertEquals(listOf("gpt-6-luna", "gpt-5.4-mini", "gpt-6.3-astra"), form.matches(8))
    }

    @Test
    fun `model list is cleaned up`() = runBlocking {
        reply(200, """{"data":[{"id":"models/gemini-9-flash"},{"id":"text-embedding-3"},{"id":"gemini-9-flash"},{"id":"gemini-9-pro"}]}""")
        val target = AiTarget(AiService.Gemini, server.url("/").toString(), "s")
        assertEquals(listOf("gemini-9-flash", "gemini-9-pro"), AiClient().models(target))
    }

    private val material = "Chlorophyll is the green pigment that absorbs light. The Calvin cycle happens in the stroma."
    private fun card(question: String, source: String = "The Calvin cycle happens in the stroma.", type: String = "qa", wrong: String = "[]") =
        """{"type":"$type","question":"$question","answer":"Stroma","wrong":$wrong,"source":"$source"}"""

    private fun make(count: Int?, text: String = material) =
        runBlocking { jobs.create("Notes", text, count, CardType.entries.toSet(), Difficulty.Medium) }

    @Test
    fun `good cards are kept, made up ones flagged and broken ones dropped`() = runBlocking {
        addKeys(AiService.Gemini)
        val id = make(null)
        val cards = listOf(
            card("Where is the Calvin cycle?", "the  calvin cycle happens in the stroma"),
            card("Made up?", "Not in the text at all."),
            card("It happens in the ____.", type = "blank"),
            card("No blank here", type = "blank"),
            card("Pick one", type = "choice", wrong = """["Nucleus","Ribosome","Vacuole"]"""),
            card("Too few", type = "choice", wrong = """["Nucleus"]"""),
            card("Repeated", type = "choice", wrong = """["Nucleus","nucleus","stroma"]"""),
            card("where is the calvin cycle?"),
            card("Odd type", type = "essay"),
        )
        answer("<think>{maybe}</think>Here you go:\n```json\n{\"cards\":[${cards.joinToString(",")}]}\n```")
        jobs.run(id)
        val job = dao.job(id)!!
        assertEquals(JobStatus.Ready, job.status)
        assertEquals(5, job.dropped)
        val made = dao.made(id)
        assertEquals(listOf("Where is the Calvin cycle?", "Made up?", "It happens in the ___.", "Pick one"), made.map { it.question })
        assertEquals(listOf(false, true, false, false), made.map { it.flagged })

        val deck = jobs.save(id, null, "Plants")
        assertEquals("Plants" to 4, decks.decks().first().single().let { it.name to it.total })
        assertEquals("the  calvin cycle happens in the stroma", decks.cards(deck).first().first { "Where" in it.question }.source)
        assertNull(dao.observeJob().first())
    }

    @Test
    fun `a paused job keeps finished parts and carries on from there`() = runBlocking {
        addKeys(AiService.Gemini)
        val long = List(3) { "Part $it. ".repeat(700) }.joinToString("\n\n")
        val id = make(3, long)
        answer("""{"cards":[${card("One")}]}""")
        reply(429, error("limit"), "Retry-After", "60")
        jobs.run(id)
        assertEquals(JobStatus.Paused, dao.job(id)!!.status)
        assertEquals(time + 60_000, dao.job(id)!!.resumeAt)
        assertEquals(1, dao.observeProgress(id).first().done)

        time += 61_000
        answer("""{"cards":[${card("Two")}]}""")
        answer("""[${card("Three")},${card("Extra")}]""")
        jobs.run(id)
        assertEquals(JobStatus.Ready, dao.job(id)!!.status)
        assertEquals(listOf("One", "Two", "Three"), dao.made(id).map { it.question })
        assertEquals(4, server.requestCount)
    }

    @Test
    fun `unreadable replies are asked for again once, then the job says so`() = runBlocking {
        addKeys(AiService.Gemini)
        val id = make(5)
        answer("Sorry, no.")
        answer("""{"cards":[{"type":""")
        jobs.run(id)
        assertEquals(JobStatus.Failed, dao.job(id)!!.status)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `an unreadable part stops the job instead of being skipped, and can be tried again`() = runBlocking {
        addKeys(AiService.Gemini)
        val id = jobs.create("Notes", List(3) { "x".repeat(5000) }.joinToString("\n\n"), null, setOf(CardType.QuestionAnswer), Difficulty.Medium)
        fun card(name: String) = """Cards for section [1]: {"cards":[{"type":"qa","question":"$name","answer":"A","source":"made up"}]} Enjoy [all]!"""
        answer(card("One"))
        repeat(2) { answer("Sorry, no.") }
        jobs.run(id)
        assertEquals(JobStatus.Failed, dao.job(id)!!.status)
        assertEquals(listOf("One"), dao.made(id).map { it.question })
        assertNull(dao.made(id).single().source)
        answer(card("Two"))
        answer(card("Three"))
        jobs.run(id)
        assertEquals(JobStatus.Ready, dao.job(id)!!.status)
        assertEquals(listOf("One", "Two", "Three"), dao.made(id).map { it.question })
    }

    @Test
    fun `a large amount is asked for in rounds that don't repeat each other`() = runBlocking {
        assertEquals(listOf(40, 40, 40), CardJobs.planParts(material, 120).map { it.second })
        assertEquals(500, CardJobs.planParts(List(3) { "x".repeat(5000) }.joinToString("\n\n"), 500).sumOf { it.second!! })

        addKeys(AiService.Gemini)
        val id = make(51)
        answer("""{"cards":[${card("First")}]}""")
        answer("""{"cards":[${card("First")},${card("Second")}]}""")
        jobs.run(id)
        assertFalse("already exist" in server.takeRequest().body!!.utf8())
        assertTrue("- First" in server.takeRequest().body!!.utf8())
        assertEquals(listOf("First", "Second"), dao.made(id).map { it.question })
        assertEquals(JobStatus.Ready, dao.job(id)!!.status)
    }

    @Test
    fun `thinking is turned down, and models that refuse that are asked without it`() {
        addKeys(AiService.OpenRouter)
        reply(400, error("Reasoning is mandatory for this endpoint and cannot be disabled."))
        reply(400, error("Unsupported"))
        repeat(2) { answer("hi") }
        repeat(2) { assertEquals("hi", ask()) }
        val sent = List(4) { JSONObject(server.takeRequest().body!!.utf8()).optJSONObject("reasoning")?.getString("effort") }
        assertEquals("the second question knows right away", listOf("none", "low", null, null), sent)
        assertEquals(KeyStatus.Ready, key(0).status)
    }

    /** Answers each part with a card named after its first word, once [together] requests are waiting. */
    private fun answerTogether(together: Int, most: AtomicInteger, limited: String? = null) {
        val all = CountDownLatch(together)
        val waiting = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val now = waiting.incrementAndGet()
                most.updateAndGet { maxOf(it, now) }
                all.countDown()
                all.await(5, TimeUnit.SECONDS)
                Thread.sleep(50)
                waiting.decrementAndGet()
                val text = JSONObject(request.body!!.utf8()).getJSONArray("messages").getJSONObject(1).getString("content")
                val name = text.substringAfter("<material>").trim().substringBefore(' ')
                if (name == limited) return MockResponse(429, headersOf("Retry-After", "60"), error("limit"))
                val content = """{"cards":[${card(name)},${card("Same in every part")}]}"""
                return MockResponse(200, headersOf(), JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", content)))).toString())
            }
        }
    }

    private val sixParts = List(6) { "Part$it " + "word ".repeat(1400) }.joinToString("\n\n")

    @Test
    fun `four parts are written at once, in the right order and without repeats`() = runBlocking {
        addKeys(AiService.Gemini)
        val most = AtomicInteger()
        answerTogether(4, most)
        val fast = CardJobs(db, ring, decks) { time }
        val id = make(null, sixParts)
        fast.run(id)
        assertEquals(4, most.get())
        assertEquals(JobStatus.Ready, dao.job(id)!!.status)
        val made = dao.made(id).map { it.question }
        assertEquals(List(6) { "Part$it" }, made - "Same in every part")
        assertEquals(7, made.size)
        assertNull(ring.asking.value)
    }

    @Test
    fun `when one request hits a limit the others are kept, and then it goes one at a time`() = runBlocking {
        addKeys(AiService.Gemini)
        val most = AtomicInteger()
        answerTogether(4, most, limited = "Part1")
        val fast = CardJobs(db, ring, decks) { time }
        val id = make(null, sixParts)
        fast.run(id)
        assertEquals(JobStatus.Paused, dao.job(id)!!.status)
        assertTrue(dao.made(id).map { it.question }.containsAll(listOf("Part0", "Part2")))

        time += 61_000
        most.set(0)
        answerTogether(1, most)
        fast.run(id)
        assertEquals(1, most.get())
        assertEquals(JobStatus.Ready, dao.job(id)!!.status)
        assertEquals(List(6) { "Part$it" }, dao.made(id).map { it.question } - "Same in every part")
    }

    @Test
    fun `cards come from different sections, and longer ones get more`() {
        val text = List(12) { "Page $it. " + "word ".repeat(200) }.joinToString("\n\n")
        val plan = CardJobs.planParts(text, 50)
        assertEquals(50, plan.sumOf { it.second!! })
        assertEquals("no text is asked about twice", plan.size, plan.map { it.first }.distinct().size)
        assertEquals(4, plan.size)
        val uneven = CardJobs.planParts("x".repeat(8000) + "\n\n" + "y".repeat(80), 10)
        assertTrue(uneven.none { it.first.startsWith("y") && it.second!! > 1 })
    }

    @Test
    fun `cards are spread over the whole text`() {
        val text = List(20) { "x".repeat(5000) }.joinToString("\n\n")
        assertEquals(10, CardJobs.planParts(text, 10).size)
        assertEquals(50, CardJobs.planParts(text, 50).sumOf { it.second!! })
        assertTrue(CardJobs.planParts(text, null).all { it.second == null })
    }
}
