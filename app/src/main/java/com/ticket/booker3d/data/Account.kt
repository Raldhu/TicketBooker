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
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.UserProfileChangeRequest
import com.ticket.booker3d.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/**
 * Sign-in through Firebase Authentication: with Google, or with an email and password.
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

    /**
     * Only accounts with a confirmed email count as signed in. Google accounts always are; an
     * email/password account is only after its confirmation link was clicked.
     */
    private fun usable(user: FirebaseUser?): FirebaseUser? = user?.takeIf { it.isEmailVerified }

    private val _user = MutableStateFlow(usable(auth?.currentUser))
    /** The signed-in user (with a confirmed email), or null. Updates on sign-in and sign-out. */
    val user: StateFlow<FirebaseUser?> = _user.asStateFlow()

    init {
        auth?.addAuthStateListener { _user.value = usable(it.currentUser) }
    }

    /** A Firebase ID token for the server. Cached by Firebase and refreshed when close to its 1-hour expiry. */
    suspend fun token(): String? = usable(auth?.currentUser)?.getIdToken(false)?.await()?.token

    sealed interface SignInResult {
        data object Done : SignInResult
        /** The user closed the picker: not an error. */
        data object Cancelled : SignInResult
        /** The account exists but its email isn't confirmed yet; a confirmation link was (re)sent to [email]. */
        data class NeedsConfirmation(val email: String) : SignInResult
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

    /**
     * Signs in with an email and password. Refused until the email is confirmed: then a new
     * confirmation link is sent, the half-finished sign-in is undone, and [SignInResult.NeedsConfirmation] returned.
     */
    suspend fun signInWithEmail(email: String, password: String): SignInResult = emailAction { auth ->
        val user = auth.signInWithEmailAndPassword(email.trim(), password).await().user ?: error("No user")
        runCatching { user.reload().await() } // the link may have been clicked since the last sign-in
        val fresh = auth.currentUser
        if (fresh == null || !fresh.isEmailVerified) {
            runCatching { fresh?.sendEmailVerification()?.await() } // ignore "too many": an earlier link still works
            auth.signOut()
            return@emailAction SignInResult.NeedsConfirmation(email.trim())
        }
        fresh.getIdToken(true).await() // a token that already says "verified"
        _user.value = usable(fresh)
        SignInResult.Done
    }

    /**
     * Makes an email/password account and sends its confirmation link. The account can't be used
     * until the link is clicked, so it is signed straight out again: the user signs in afterwards.
     */
    suspend fun signUp(name: String, email: String, password: String): SignInResult = emailAction { auth ->
        val user = auth.createUserWithEmailAndPassword(email.trim(), password).await().user ?: error("No user")
        try {
            if (name.isNotBlank()) {
                user.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(name.trim()).build()).await()
            }
            user.sendEmailVerification().await()
        } finally {
            auth.signOut()
        }
        SignInResult.NeedsConfirmation(email.trim())
    }

    /** Sends the confirmation link again (signing in briefly to do so). */
    suspend fun resendConfirmation(email: String, password: String): SignInResult = emailAction { auth ->
        val user = auth.signInWithEmailAndPassword(email.trim(), password).await().user ?: error("No user")
        try {
            if (user.isEmailVerified) return@emailAction SignInResult.Failed("This email is already confirmed. Sign in.")
            user.sendEmailVerification().await()
        } finally {
            if (auth.currentUser?.isEmailVerified != true) auth.signOut()
        }
        SignInResult.NeedsConfirmation(email.trim())
    }

    /** Emails a password-reset link. */
    suspend fun sendPasswordReset(email: String): SignInResult = emailAction {
        it.sendPasswordResetEmail(email.trim()).await()
        SignInResult.Done
    }

    private suspend fun emailAction(block: suspend (FirebaseAuth) -> SignInResult): SignInResult {
        val auth = auth ?: return SignInResult.Failed("Sign-in isn't set up in this build.")
        return try {
            block(auth)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthWeakPasswordException) {
            SignInResult.Failed("Choose a stronger password: at least 6 characters.")
        } catch (e: FirebaseAuthUserCollisionException) {
            SignInResult.Failed("An account with this email already exists. Sign in instead (or use Google if you made it that way).")
        } catch (e: FirebaseAuthInvalidUserException) {
            SignInResult.Failed("No account with this email. Sign up first.")
        } catch (e: FirebaseAuthInvalidCredentialsException) {
            SignInResult.Failed(
                if (e.errorCode == "ERROR_INVALID_EMAIL") "That doesn't look like an email address."
                else "Wrong email or password.",
            )
        } catch (e: FirebaseTooManyRequestsException) {
            SignInResult.Failed("Too many attempts, or too many emails sent. Wait a few minutes and try again.")
        } catch (e: FirebaseNetworkException) {
            SignInResult.Failed("No internet connection.")
        } catch (e: Exception) {
            SignInResult.Failed(e.message ?: "Something went wrong.")
        }
    }

    /** Signs out of Firebase and forgets the chosen Google account, so the picker shows again next time. */
    suspend fun signOut(context: Context) {
        auth?.signOut()
        runCatching { CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest()) }
    }
}
