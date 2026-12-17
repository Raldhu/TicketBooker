package com.ticket.booker3d.data

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.ticket.booker3d.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/**
 * Sign-in with Google through Firebase Authentication.
 *
 * How it fits together:
 * 1. Android's Credential Manager shows the Google account picker and returns a Google ID token.
 * 2. Firebase exchanges it for a Firebase user (a stable `uid`, the email, the name).
 * 3. Every request to our server carries a fresh Firebase ID token ([token]); the server checks
 *    its signature with Google's public keys, so nobody can pretend to be someone else.
 *
 * Firebase is set up here from BuildConfig (read from google-services.json at build time) rather
 * than by the google-services Gradle plugin. Without that file [enabled] is false and the app runs
 * without sign-in, as before.
 */
class Account(context: Context) {

    val enabled: Boolean = BuildConfig.FIREBASE_PROJECT_ID.isNotEmpty()

    private val auth: FirebaseAuth? = if (!enabled) null else {
        val app = FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder()
                .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                .setApiKey(BuildConfig.FIREBASE_API_KEY)
                .build(),
        )
        FirebaseAuth.getInstance(app)
    }

    private val _user = MutableStateFlow(auth?.currentUser)
    /** The signed-in user, or null. Updates on sign-in and sign-out. */
    val user: StateFlow<FirebaseUser?> = _user.asStateFlow()

    init {
        auth?.addAuthStateListener { _user.value = it.currentUser }
    }

    /** A Firebase ID token for the server. Cached by Firebase and refreshed when close to its 1-hour expiry. */
    suspend fun token(): String? = auth?.currentUser?.getIdToken(false)?.await()?.token

    sealed interface SignInResult {
        data object Done : SignInResult
        /** The user closed the picker: not an error. */
        data object Cancelled : SignInResult
        data class Failed(val message: String) : SignInResult
    }

    /** Shows Google's account picker (needs an Activity [context]) and signs in to Firebase with the chosen account. */
    suspend fun signInWithGoogle(context: Context): SignInResult {
        val auth = auth ?: return SignInResult.Failed("Sign-in isn't set up in this build.")
        return try {
            val option = GetSignInWithGoogleOption.Builder(BuildConfig.FIREBASE_WEB_CLIENT_ID).build()
            val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
            val credential = CredentialManager.create(context).getCredential(context, request).credential
            if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                return SignInResult.Failed("Google didn't return an account.")
            }
            val googleToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
            auth.signInWithCredential(GoogleAuthProvider.getCredential(googleToken, null)).await()
            SignInResult.Done
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            SignInResult.Cancelled
        } catch (e: NoCredentialException) {
            SignInResult.Failed("No Google account on this phone. Add one in Settings › Accounts, then try again.")
        } catch (e: GetCredentialException) {
            SignInResult.Failed("Google sign-in failed: ${e.message ?: e.type}")
        } catch (e: Exception) {
            // Typically a network problem, or this build's signing key not being registered in Firebase.
            SignInResult.Failed("Sign-in failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Signs out of Firebase and forgets the chosen Google account, so the picker shows again next time. */
    suspend fun signOut(context: Context) {
        auth?.signOut()
        runCatching { CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest()) }
    }
}
