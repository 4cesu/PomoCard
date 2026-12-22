package com.pomocard

import android.app.Application
import androidx.room.Room
import com.pomocard.ai.AiClient
import com.pomocard.ai.CardJobs
import com.pomocard.ai.KeyRing
import com.pomocard.ai.KeystoreBox
import com.pomocard.ai.MakeCardsWorker
import com.pomocard.cloud.AccountStore
import com.pomocard.cloud.CloudApi
import com.pomocard.cloud.Sync
import com.pomocard.data.Backup
import com.pomocard.data.DeckRepository
import com.pomocard.data.PomocardDb
import com.pomocard.data.SettingsStore
import com.pomocard.study.FocusTimer
import com.pomocard.update.Updater

/** Holds the parts every screen and background task shares. */
class PomocardApp : Application() {
    val db by lazy { Room.databaseBuilder(this, PomocardDb::class.java, "pomocard.db").build() }
    val decks by lazy { DeckRepository(db.dao()) }
    val settings by lazy { SettingsStore(this) }
    val box by lazy { KeystoreBox() }
    val ai by lazy { AiClient() }
    val backup by lazy { Backup(db, settings) }
    val sync by lazy { Sync(db, settings, AccountStore(this, box), CloudApi(), box, { MakeCardsWorker.stop(this) }) }
    val updater by lazy { Updater(this, settings) }
    val timer by lazy { FocusTimer(settings, db.dao(), { TimerAlarm.set(this, it) }) }
    val jobs by lazy { CardJobs(db, KeyRing(db.aiDao(), box, ai), decks) }
}
