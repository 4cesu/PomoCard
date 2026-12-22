package com.pomocard.cloud

import android.app.Activity
import android.util.Base64
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import java.security.MessageDigest
import java.security.SecureRandom

// Names the project's sign-in check at Google. Public, like the address of a website.
private const val GOOGLE_CLIENT_ID = "171381410907-6mblfnmf39qakp7avndkccj0tpc4r9u9.apps.googleusercontent.com"
private const val NONCE_BYTES = 32

class GoogleSignInError(message: String) : Exception(message)

/** Google's proof of who the user is, tied to the one-time [nonce] so it can't be used again. */
class GoogleToken(val token: String, val nonce: String)

/** Shows Google's account picker. Null when the user closes it. */
suspend fun askGoogle(activity: Activity): GoogleToken? {
    val nonce = Base64.encodeToString(ByteArray(NONCE_BYTES).also(SecureRandom()::nextBytes), Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
    val hashed = MessageDigest.getInstance("SHA-256").digest(nonce.toByteArray()).joinToString("") { "%02x".format(it) }
    val option = GetSignInWithGoogleOption.Builder(GOOGLE_CLIENT_ID).setNonce(hashed).build()
    return try {
        val answer = CredentialManager.create(activity).getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build())
        GoogleToken(GoogleIdTokenCredential.createFrom(answer.credential.data).idToken, nonce)
    } catch (_: GetCredentialCancellationException) {
        null
    } catch (_: NoCredentialException) {
        throw GoogleSignInError("There's no Google account on this phone. Add one in Android's settings, then try again.")
    } catch (e: GetCredentialException) {
        Log.w("Pomocard", "Google sign-in failed: ${e.type}")
        throw GoogleSignInError("Google sign-in didn't work. Check your internet connection and that Google Play services is up to date.")
    } catch (_: GoogleIdTokenParsingException) {
        throw GoogleSignInError("Google sign-in sent an answer Pomocard couldn't read. Update the app and try again.")
    }
}

/** Makes Google ask which account to use next time. */
suspend fun forgetGoogle(activity: Activity) {
    try {
        CredentialManager.create(activity).clearCredentialState(ClearCredentialStateRequest())
    } catch (e: ClearCredentialException) {
        Log.w("Pomocard", "Couldn't clear the Google choice: ${e.type}")
    }
}
