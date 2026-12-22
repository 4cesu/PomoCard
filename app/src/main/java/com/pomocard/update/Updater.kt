package com.pomocard.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import com.pomocard.ai.await
import com.pomocard.data.SettingsStore
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject

/** GitHub's newest finished version. Pre-releases are left out, so those can be used for testing. */
private const val LATEST = "https://api.github.com/repos/4cesu/PomoCard/releases/latest"
private const val MAX_BYTES = 200L * 1024 * 1024
private const val NOT_FOUND = 404
private const val FRESH_MS = 3_600_000L

data class UpdateStatus(
    /** A version newer than this one, if there is any. */
    val release: AppRelease? = null,
    val checking: Boolean = false,
    /** From 0 to 1 while downloading. */
    val progress: Float? = null,
    /** Android is putting the new version in place. */
    val installing: Boolean = false,
    /** Android's own question, which has to be shown while the app is open. */
    val question: Intent? = null,
    val problem: String? = null,
    /** True while the update window is open. */
    val showing: Boolean = false,
) {
    val busy get() = progress != null || installing
}

/** Finds, downloads and installs new versions of this app. */
class Updater(
    private val context: Context,
    private val settings: SettingsStore,
    private val latest: String = LATEST,
    // An update may take a while on a slow connection, but never moves to an unencrypted address.
    private val http: OkHttpClient = OkHttpClient.Builder().followSslRedirects(false).readTimeout(60, TimeUnit.SECONDS).build(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    // Not tied to a screen, so leaving one doesn't stop a download.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(UpdateStatus())

    @Volatile
    private var checkedAt: Long? = null
    val status: StateFlow<UpdateStatus> = _status.asStateFlow()

    val installed: String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    /**
     * Offers a new version whenever the app comes to the front, unless the user said "Later" to it.
     * What the background check already found is used, so GitHub isn't asked every time.
     */
    fun checkQuietly() {
        scope.launch {
            val fresh = checkedAt.let { it != null && now() - it in 0..FRESH_MS }
            val release = (if (fresh) _status.value.release else check()) ?: return@launch
            settings.setNoticedVersion(release.version)
            if (settings.laterVersion.first() != release.version) _status.update { it.copy(showing = true) }
        }
    }

    /** The user asked, so the answer is shown even when it is "no". */
    fun checkNow() {
        if (_status.value.checking) return
        scope.launch { if (check() != null) _status.update { it.copy(showing = true) } }
    }

    /** Returns the new version, or null when there is none or it couldn't be checked. */
    suspend fun check(): AppRelease? {
        if (_status.value.busy) return null
        _status.update { it.copy(checking = true, problem = null) }
        var problem: String? = null
        val found = try {
            fetchLatest()?.takeIf { isNewer(it.version, installed) }
        } catch (e: IOException) {
            Log.w("Pomocard", "Couldn't check for updates", e)
            problem = "Couldn't check for updates. Check your internet connection."
            _status.value.release
        } catch (e: JSONException) {
            Log.w("Pomocard", "Unreadable release", e)
            problem = "Couldn't check for updates. Try again later."
            _status.value.release
        }
        if (problem == null) checkedAt = now()
        _status.update { it.copy(release = found, checking = false, problem = problem) }
        return found
    }

    private suspend fun fetchLatest(): AppRelease? {
        val request = Request.Builder().url(latest).header("Accept", "application/vnd.github+json").build()
        return http.newCall(request).await().use { reply ->
            if (reply.code == NOT_FOUND) return null
            if (!reply.isSuccessful) throw IOException("Code ${reply.code}")
            readRelease(JSONObject(withContext(Dispatchers.IO) { reply.body.string() }))
        }
    }

    fun later() {
        val version = _status.value.release?.version ?: return
        _status.update { it.copy(showing = false) }
        scope.launch { settings.setLaterVersion(version) }
    }

    fun update() {
        val release = _status.value.release ?: return
        if (_status.value.busy) return
        _status.update { it.copy(progress = 0f, problem = null) }
        scope.launch {
            try {
                val file = download(release)
                _status.update { it.copy(progress = null, installing = true) }
                install(file)
            } catch (e: IOException) {
                Log.w("Pomocard", "Couldn't download the update", e)
                failed("The download didn't finish. Check your internet connection and free space, then try again.")
            } catch (e: SecurityException) {
                Log.w("Pomocard", "Not allowed to install", e)
                failed("Android didn't allow the update.")
            }
        }
    }

    /** Downloads to a private folder and checks that the file is complete and unchanged. */
    internal suspend fun download(release: AppRelease): File = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "update.apk")
        val hash = MessageDigest.getInstance("SHA-256")
        var done = 0L
        http.newCall(Request.Builder().url(release.url).build()).await().use { reply ->
            if (!reply.isSuccessful) throw IOException("Code ${reply.code}")
            file.outputStream().use { out ->
                val input = reply.body.byteStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    done += count
                    if (done > minOf(release.size, MAX_BYTES)) throw IOException("Too large")
                    hash.update(buffer, 0, count)
                    out.write(buffer, 0, count)
                    _status.update { it.copy(progress = done.toFloat() / release.size) }
                }
            }
        }
        val fingerprint = hash.digest().joinToString("") { "%02x".format(it) }
        if (done != release.size || (release.sha256 != null && !release.sha256.equals(fingerprint, ignoreCase = true))) {
            file.delete()
            throw IOException("The file is damaged")
        }
        file
    }

    /** Hands the file to Android, which only accepts this same app signed with the same key. */
    private fun install(file: File) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { installer.abandonSession(it.sessionId) }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(file.length())
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        installer.openSession(installer.createSession(params)).use { session ->
            session.openWrite("app", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            file.delete()
            // Android fills in the result, so this has to be changeable.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(context, 0, Intent(context, UpdateReceiver::class.java), flags).intentSender)
        }
    }

    internal fun ask(question: Intent) = _status.update { it.copy(question = question) }

    fun asked() = _status.update { it.copy(question = null) }

    internal fun failed(problem: String?) =
        _status.update { it.copy(progress = null, installing = false, question = null, problem = problem) }
}
