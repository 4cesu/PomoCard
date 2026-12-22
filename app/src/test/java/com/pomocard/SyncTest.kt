package com.pomocard

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pomocard.ai.SecretBox
import com.pomocard.cloud.AccountStore
import com.pomocard.cloud.CloudApi
import com.pomocard.cloud.Sync
import com.pomocard.cloud.SyncResult
import com.pomocard.data.AiService
import com.pomocard.data.ApiKey
import com.pomocard.data.AppTheme
import com.pomocard.data.CardDraft
import com.pomocard.data.DeckRepository
import com.pomocard.data.KeyStatus
import com.pomocard.data.FocusSession
import com.pomocard.data.PomocardDb
import com.pomocard.data.SettingsStore
import com.pomocard.study.Rating
import com.pomocard.study.TimerLengths
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Two phones and one account, against a pretend server with the same rules as supabase/migrations. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SyncTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var time = Instant.parse("2026-03-01T08:00:00Z").toEpochMilli()
    private val cloud = FakeCloud()
    private val server = MockWebServer().apply { dispatcher = cloud }
    private val phones = mutableListOf<Phone>()

    private inner class Phone {
        val db = Room.inMemoryDatabaseBuilder(context, PomocardDb::class.java).allowMainThreadQueries().build()
        private fun store() = PreferenceDataStoreFactory.create { File(context.cacheDir, "${UUID.randomUUID()}.preferences_pb") }
        val settings = SettingsStore(store()) { time }
        val box = object : SecretBox {
            override fun lock(text: String) = text.reversed()
            override fun unlock(locked: String) = locked.reversed()
        }
        val account = AccountStore(store(), box)
        var stopped = 0
        val sync = Sync(db, settings, account, CloudApi(server.url("/").toString().trimEnd('/')) { time }, box, { stopped++ }) { time }
        val repo = DeckRepository(db.dao(), object : Clock() {
            override fun getZone(): ZoneId = ZoneId.of("Asia/Manila")
            override fun withZone(zone: ZoneId) = this
            override fun instant(): Instant = Instant.ofEpochMilli(time)
        })

        init {
            phones += this
        }

        suspend fun addKey(id: String, secret: String, model: String = "m") =
            db.aiDao().saveKey(ApiKey(id, AiService.Gemini, "Mine", AiService.Gemini.baseUrl, model, box.lock(secret), 0))

        suspend fun secrets() = db.aiDao().keys().map { box.unlock(it.secret) }

        suspend fun signIn(user: String = "sam") = assertEquals(SyncResult.Done, sync.signIn(user, "nonce"))
        suspend fun sync() = assertEquals(SyncResult.Done, sync.sync())
    }

    @Before
    fun start() = server.start()

    @After
    fun stop() {
        phones.forEach { it.db.close() }
        server.close()
    }

    private fun later(ms: Long = 1000) {
        time += ms
    }

    @Test
    fun `everything follows the user to a new phone`() = runBlocking {
        val old = Phone()
        val deck = old.repo.createDeck("Biology")
        repeat(450) { old.repo.addCard(deck, CardDraft(question = "Q$it", answer = "A")) }
        old.repo.review(old.repo.dueCards(deck).first(), Rating.Good, 900)
        old.db.dao().insertFocus(FocusSession("f", 5, 60_000, 3))
        old.addKey("k", "TOP-SECRET")
        old.settings.setTheme(AppTheme.Pink)
        old.settings.setLengths(TimerLengths(45, 10, 30))
        old.signIn()
        assertEquals(0, old.sync.unsent())

        val new = Phone().apply { signIn() }
        val (a, b) = old.db.dao() to new.db.dao()
        assertEquals(a.allDecks(), b.allDecks())
        assertEquals(a.allCards().toSet(), b.allCards().toSet())
        assertEquals(a.allSchedules().toSet(), b.allSchedules().toSet())
        assertEquals(a.allLogs(), b.allLogs())
        assertEquals(a.allFocus(), b.allFocus())
        assertEquals(old.db.aiDao().keys(), new.db.aiDao().keys())
        assertEquals("TOP-SECRET", new.secrets().single())
        assertEquals(AppTheme.Pink to TimerLengths(45, 10, 30), new.settings.theme.first() to new.settings.lengths.first())
        assertEquals("sam@example.com", new.sync.account.first()!!.email)
        val sent = cloud.saves
        new.sync()
        assertEquals("nothing new, so nothing is sent", sent, cloud.saves)
    }

    @Test
    fun `studying offline on two phones loses no review`() = runBlocking {
        val a = Phone()
        val deck = a.repo.createDeck("Biology")
        a.repo.addCard(deck, CardDraft(question = "Q", answer = "A"))
        a.signIn()
        val b = Phone().apply { signIn() }
        later()
        a.repo.review(a.repo.dueCards(deck).single(), Rating.Again, 100)
        later()
        val last = b.repo.review(b.repo.dueCards(deck).single(), Rating.Easy, 100).schedule
        later()
        // Touches A's schedule later than B's review, but B's review is still the latest one.
        a.db.dao().saveSchedule(a.db.dao().allSchedules().single().copy(updatedAt = time))
        listOf(b, a, b, a).forEach { it.sync() }
        listOf(a, b).forEach { phone ->
            assertEquals(2, phone.db.dao().allLogs().size)
            assertEquals(last.due to last.stability, phone.db.dao().allSchedules().single().let { it.due to it.stability })
            assertEquals(0, phone.sync.unsent())
        }
    }

    @Test
    fun `the newest edit wins and deleting works across phones`() = runBlocking {
        val a = Phone()
        val deck = a.repo.createDeck("Old name")
        val gone = a.repo.createDeck("Gone")
        a.signIn()
        val b = Phone().apply { signIn() }
        later()
        a.repo.renameDeck(deck, "From A")
        later()
        b.repo.renameDeck(deck, "From B")
        b.repo.setExamDay(deck, LocalDate.of(2026, 5, 1))
        b.repo.deleteDeck(gone)
        listOf(b, a, b).forEach { it.sync() }
        listOf(a, b).forEach { phone ->
            val shown = phone.repo.decks().first().single()
            assertEquals("From B" to LocalDate.of(2026, 5, 1).toEpochDay(), shown.name to shown.examDay)
        }
    }

    @Test
    fun `a phone with a slow clock still sends its edits`() = runBlocking {
        val a = Phone()
        val deck = a.repo.createDeck("Name")
        a.repo.addCard(deck, CardDraft(question = "Q", answer = "A\u0000"))
        a.settings.setTheme(AppTheme.Blue)
        a.signIn()
        val b = Phone().apply { signIn() }
        later(-600_000)
        b.repo.renameDeck(deck, "Renamed")
        b.repo.review(b.repo.allCards(deck).single(), Rating.Good, 100)
        b.repo.updateCard(b.db.dao().allCards().single(), CardDraft(question = "New", answer = "A"))
        b.settings.setTheme(AppTheme.Dark)
        b.sync()
        a.sync()
        assertEquals("Renamed", a.repo.decks().first().single().name)
        assertEquals("New", a.db.dao().allCards().single().question)
        assertEquals(b.db.dao().allSchedules(), a.db.dao().allSchedules())
        assertEquals(AppTheme.Dark, a.settings.theme.first())
    }

    @Test
    fun `AI keys change and disappear on every phone, but a resting key rests only where it ran out`() = runBlocking {
        val a = Phone().apply { addKey("k", "ONE"); signIn() }
        // The same key typed on the second phone doesn't show up twice, but one for another model stays.
        val b = Phone().apply { addKey("typed-again", "ONE"); addKey("other-model", "ONE", "m2"); signIn() }
        assertEquals(setOf("k", "other-model"), b.db.aiDao().keys().map { it.id }.toSet())
        a.sync()
        a.db.aiDao().setKeyStatus("k", KeyStatus.Resting, 99, 2, "Limit")
        assertEquals("resting isn't synced", 0, a.sync.unsent())
        b.db.aiDao().setKeyEnabled("k", false, System.currentTimeMillis())
        listOf(b, a).forEach { it.sync() }
        a.db.aiDao().keys().single { it.id == "k" }.let { assertEquals(false to KeyStatus.Resting, it.enabled to it.status) }
        b.addKey("k", "TWO")
        listOf(b, a).forEach { it.sync() }
        assertTrue("TWO" in a.secrets())
        assertEquals(KeyStatus.Ready, a.db.aiDao().keys().single { it.id == "k" }.status)

        a.db.aiDao().deleteKey("k", System.currentTimeMillis())
        listOf(a, b).forEach { it.sync() }
        assertEquals(listOf("other-model"), b.db.aiDao().keys().map { it.id })
        assertFalse("a deleted key is wiped online too", "TWO" in cloud.contents)
    }

    @Test
    fun `a key from the account can't point a known service at another address`() = runBlocking {
        val a = Phone()
        a.db.aiDao().saveKey(ApiKey("bad", AiService.Gemini, "x", "https://evil.example/", "m", a.box.lock("ONE"), 0))
        a.db.aiDao().saveKey(ApiKey("open", AiService.Custom, "x", "http://plain.example/", "m", a.box.lock("ONE"), 1))
        a.signIn()
        val b = Phone().apply { signIn() }
        assertEquals(AiService.Gemini.baseUrl, b.db.aiDao().keys().single().baseUrl)
    }

    @Test
    fun `another person's decks are never added to an account without asking`() = runBlocking {
        val phone = Phone()
        phone.repo.createDeck("Sam's")
        phone.addKey("k", "SAMS-KEY")
        phone.signIn("sam")
        phone.sync.signOut(removeDecks = false)

        assertEquals(SyncResult.NeedsChoice, phone.sync.signIn("kim", "nonce"))
        assertTrue(phone.sync.status.value.choosing)
        phone.sync.choose(null)
        assertNull("cancelled", phone.sync.account.first())
        assertEquals("nothing reached Kim", 0, cloud.sizeOf("kim"))

        phone.sync.signIn("kim", "nonce")
        assertEquals(SyncResult.Done, phone.sync.choose(removeDecks = true))
        assertTrue(phone.db.dao().allDecks().isEmpty())
        assertEquals(1, phone.stopped)
        assertTrue(phone.secrets().isEmpty())
        assertEquals(0 to 2, cloud.sizeOf("kim") to cloud.sizeOf("sam"))

        phone.repo.createDeck("Kim's")
        phone.sync()
        phone.sync.signOut(removeDecks = false)
        phone.signIn("kim")
        assertEquals("the same person isn't asked", 1, cloud.sizeOf("kim"))
    }

    @Test
    fun `an expired sign-in renews itself and an ended one signs out but keeps the decks`() = runBlocking {
        val phone = Phone()
        phone.repo.createDeck("Biology")
        phone.signIn()
        later(2 * 3_600_000)
        phone.sync()
        assertEquals(1, cloud.renewals)
        cloud.revokeAccess()
        phone.sync()
        assertEquals("a refused pass is renewed too", 2, cloud.renewals)

        cloud.revokeEverything()
        assertEquals(SyncResult.SignedOut, phone.sync.sync())
        assertNull(phone.sync.account.first())
        assertNotNull(phone.sync.status.value.problem)
        assertEquals(1, phone.repo.decks().first().size)
    }

    @Test
    fun `without internet changes wait and one bad item doesn't block the rest`() = runBlocking {
        val phone = Phone()
        phone.signIn()
        phone.repo.createDeck("Good")
        phone.repo.createDeck("REFUSED")
        cloud.broken = true
        assertEquals(SyncResult.Failed, phone.sync.sync())
        assertEquals(2, phone.sync.unsent())
        cloud.broken = false
        assertEquals(SyncResult.Failed, phone.sync.sync())
        assertEquals("only the refused one is left", 1, phone.sync.unsent())
        server.close()
        assertEquals(SyncResult.Offline, phone.sync.sync())
        assertNotNull("still signed in", phone.sync.account.first())
    }

    @Test
    fun `signing out can keep or remove the decks and deleting empties the cloud`() = runBlocking {
        val phone = Phone()
        phone.repo.createDeck("Biology")
        phone.signIn()
        phone.sync.signOut(removeDecks = true)
        assertTrue(phone.db.dao().allDecks().isEmpty())
        assertNull(phone.account.session())
        assertEquals("nothing was deleted online", 1, cloud.size)
        phone.signIn()
        assertEquals("the decks come back", 1, phone.db.dao().allDecks().size)
        phone.sync.signOut(removeDecks = false)
        assertEquals(1, phone.db.dao().allDecks().size)
        phone.signIn()
        assertEquals(SyncResult.Done, phone.sync.deleteAccount())
        assertEquals(0, cloud.size)
        assertEquals(1, phone.db.dao().allDecks().size)
        assertNull(phone.sync.account.first())
    }
}

/** Same rules as the real table: newest wins, every change gets the next number, pages of 500. */
private class FakeCloud : Dispatcher() {
    private val accounts = mutableMapOf<String, MutableMap<String, JSONObject>>()
    private var seq = 0L
    private var count = 0
    private val passes = mutableMapOf<String, String>()
    private val renewable = mutableMapOf<String, String>()
    var broken = false
    var renewals = 0
    var saves = 0
    val size get() = accounts.values.sumOf { it.size }
    val contents get() = accounts.toString()

    fun sizeOf(user: String) = accounts[user]?.size ?: 0

    fun revokeAccess() = passes.clear()

    fun revokeEverything() {
        passes.clear()
        renewable.clear()
    }

    private fun answer(code: Int, body: String = "") = MockResponse.Builder().code(code).body(body).build()

    @Synchronized
    override fun dispatch(request: RecordedRequest): MockResponse {
        val body = request.body?.utf8().orEmpty()
        val path = request.url.encodedPath
        if (path == "/auth/v1/token") {
            val user = if (request.url.queryParameter("grant_type") == "refresh_token") {
                renewals++
                // Each renewal works once.
                renewable.remove(JSONObject(body).getString("refresh_token")) ?: return answer(400)
            } else {
                JSONObject(body).getString("id_token")
            }
            count++
            passes["Bearer access$count"] = user
            renewable["refresh$count"] = user
            return answer(200, """{"access_token":"access$count","refresh_token":"refresh$count","expires_in":3600,"user":{"id":"$user","email":"$user@example.com"}}""")
        }
        if (broken) return answer(500)
        if (path == "/auth/v1/logout") return answer(204)
        val user = passes[request.headers["Authorization"]] ?: return answer(401)
        val rows = accounts.getOrPut(user) { linkedMapOf() }
        return when {
            path.endsWith("/rpc/delete_account") -> answer(204).also { rows.clear() }
            request.method == "GET" -> {
                val after = request.url.queryParameter("seq")!!.removePrefix("gt.").toLong()
                answer(200, JSONArray(rows.values.filter { it.getLong("seq") > after }.sortedBy { it.getLong("seq") }.take(500)).toString())
            }
            else -> save(rows, JSONArray(body))
        }
    }

    private fun save(rows: MutableMap<String, JSONObject>, items: JSONArray): MockResponse {
        saves++
        val all = List(items.length(), items::getJSONObject)
        if (all.any { it.toString().contains("REFUSED") }) return answer(400)
        all.forEach { item ->
            val key = item.getString("kind") + item.getString("id")
            val mine = rows[key]
            if (mine == null || item.getLong("updated_at") > mine.getLong("updated_at")) rows[key] = item.put("seq", ++seq)
        }
        return answer(201)
    }
}
