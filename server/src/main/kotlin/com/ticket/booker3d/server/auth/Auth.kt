package com.ticket.booker3d.server.auth

import com.auth0.jwk.JwkProvider
import com.auth0.jwk.JwkProviderBuilder
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.exceptions.JWTVerificationException
import com.auth0.jwt.interfaces.DecodedJWT
import com.auth0.jwt.interfaces.RSAKeyProvider
import com.ticket.booker3d.api.Wire
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import java.net.URI
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.TimeUnit

/** Who is calling. [email] is only set when Google/Firebase has verified it. */
data class AuthUser(val uid: String, val email: String? = null, val name: String? = null)

/** Works out the caller from a request's headers; null means "not signed in". */
interface Authenticator {
    fun authenticate(headers: Headers): AuthUser?

    /** Whether [user] may use the gate scanner. */
    fun isStaff(user: AuthUser): Boolean
}

/**
 * Development mode: trusts the X-User-Id header, as before login existed. Used by the tests, and
 * by the server when no Firebase project is configured. Everyone counts as staff.
 */
object DevAuthenticator : Authenticator {
    override fun authenticate(headers: Headers): AuthUser? =
        headers[Wire.USER_HEADER]?.takeIf { it.isNotBlank() }?.let { AuthUser(it) }

    override fun isStaff(user: AuthUser) = true
}

/**
 * Real sign-in: the app sends `Authorization: Bearer <Firebase ID token>`. A token is a JWT signed
 * by Google; it's accepted only if:
 * - its signature checks out against Google's published public keys (fetched and cached),
 * - it was issued for this Firebase project (issuer and audience),
 * - it hasn't expired (tokens last an hour; the app refreshes them),
 * - for email/password accounts, the email has been confirmed.
 *
 * The user's ID is the token's subject (Firebase's uid). No secret or service account is needed:
 * checking only uses public keys.
 */
class FirebaseAuthenticator(
    private val projectId: String,
    private val staffEmails: Set<String> = emptySet(),
    keys: JwkProvider = googleKeys(),
) : Authenticator {

    private val verifier = JWT.require(Algorithm.RSA256(object : RSAKeyProvider {
        override fun getPublicKeyById(keyId: String?): RSAPublicKey = keys.get(keyId).publicKey as RSAPublicKey
        override fun getPrivateKey(): RSAPrivateKey? = null
        override fun getPrivateKeyId(): String? = null
    }))
        .withIssuer("https://securetoken.google.com/$projectId")
        .withAudience(projectId)
        .acceptLeeway(60) // tolerate a minute of clock difference
        .build()

    override fun authenticate(headers: Headers): AuthUser? {
        val token = headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val jwt = try {
            verifier.verify(token)
        } catch (e: JWTVerificationException) {
            return null
        } catch (e: com.auth0.jwk.JwkException) {
            return null // unknown key ID, or Google's keys couldn't be fetched
        }
        return userFrom(jwt)
    }

    override fun isStaff(user: AuthUser) = user.email != null && user.email in staffEmails

    companion object {
        /** Who a token is about; null if they may not sign in. Check that the token is genuine first. */
        internal fun userFrom(jwt: DecodedJWT): AuthUser? {
            val uid = jwt.subject?.takeIf { it.isNotBlank() && it.length <= 128 } ?: return null
            val verified = jwt.getClaim("email_verified").asBoolean() == true
            // Email/password accounts may only be used once their email is confirmed (as the app requires).
            val provider = jwt.getClaim("firebase").asMap()?.get("sign_in_provider") as? String
            if (provider == "password" && !verified) return null
            return AuthUser(
                uid = uid,
                email = jwt.getClaim("email").asString()?.lowercase()?.takeIf { verified },
                name = jwt.getClaim("name").asString(),
            )
        }

        /** Google's public keys for Firebase ID tokens, as JWKS. Cached; refetched when a new key ID appears. */
        fun googleKeys(): JwkProvider =
            JwkProviderBuilder(URI("https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com").toURL())
                .cached(10, 6, TimeUnit.HOURS)
                .rateLimited(10, 1, TimeUnit.MINUTES)
                .build()
    }
}
