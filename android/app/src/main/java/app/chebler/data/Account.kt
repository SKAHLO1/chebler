package app.chebler.data

import org.json.JSONObject

/**
 * The person using the app, from Firebase Authentication (Google or email and password).
 *
 * An account only opens the app. It never authorizes an API action or a payout: the
 * Chebler API and Firestore rules accept only wallet-bound sessions (token claim
 * `wallet == uid`), and every agreement action is still signed by the wallet.
 * No account token is stored on the device.
 */
data class Account(val uid: String, val email: String?, val displayName: String?, val provider: String) {
    val label: String get() = email ?: displayName ?: "Signed in"
    val providerLabel: String get() = if (provider == "google.com") "Google" else "Email and password"
}

class AccountException(message: String) : Exception(message)

/** Firebase Authentication over its REST API, using the app's public Firebase Web API key. */
class AccountApi(private val apiKey: String, private val base: String = "https://identitytoolkit.googleapis.com/v1") {
    val configured: Boolean get() = apiKey.isNotBlank()

    suspend fun signUp(email: String, password: String): Account {
        val j = call("signUp", JSONObject().put("email", email.trim()).put("password", password).put("returnSecureToken", true))
        // Best effort: the account works without it, so a failed verification email never blocks sign-up.
        runCatching { call("sendOobCode", JSONObject().put("requestType", "VERIFY_EMAIL").put("idToken", j.getString("idToken"))) }
        return Account(j.getString("localId"), j.str("email"), null, "password")
    }

    suspend fun signIn(email: String, password: String): Account {
        val j = call("signInWithPassword", JSONObject().put("email", email.trim()).put("password", password).put("returnSecureToken", true))
        return Account(j.getString("localId"), j.str("email"), j.str("displayName"), "password")
    }

    /** Exchange a Google ID token from Credential Manager for a Firebase account. */
    suspend fun signInWithGoogle(googleIdToken: String): Account {
        val j = call("signInWithIdp", JSONObject()
            .put("postBody", "id_token=$googleIdToken&providerId=google.com")
            .put("requestUri", "http://localhost")
            .put("returnSecureToken", true))
        return Account(j.getString("localId"), j.str("email"), j.str("displayName"), "google.com")
    }

    suspend fun sendPasswordReset(email: String) {
        call("sendOobCode", JSONObject().put("requestType", "PASSWORD_RESET").put("email", email.trim()))
    }

    private suspend fun call(method: String, body: JSONObject): JSONObject {
        if (!configured) throw AccountException("Sign-in is not configured in this build.")
        return try {
            httpJson("POST", "$base/accounts:$method?key=$apiKey", body)
        } catch (e: HttpException) {
            throw AccountException(friendlyAuthError(e.message))
        } catch (e: OfflineException) {
            throw AccountException("You appear to be offline. Check your connection and try again.")
        }
    }
}

/** Firebase returns codes such as `WEAK_PASSWORD : Password should be at least 6 characters`. */
fun friendlyAuthError(raw: String): String = when (raw.substringBefore(" ").substringBefore(":").trim()) {
    "EMAIL_EXISTS" -> "An account with this email already exists. Sign in instead."
    "INVALID_LOGIN_CREDENTIALS", "INVALID_PASSWORD", "EMAIL_NOT_FOUND" -> "Email or password is incorrect."
    "INVALID_EMAIL", "MISSING_EMAIL" -> "Enter a valid email address."
    "WEAK_PASSWORD" -> "Choose a stronger password of at least $MIN_PASSWORD characters."
    "MISSING_PASSWORD" -> "Enter your password."
    "USER_DISABLED" -> "This account has been disabled."
    "TOO_MANY_ATTEMPTS_TRY_LATER" -> "Too many attempts. Wait a few minutes and try again."
    "OPERATION_NOT_ALLOWED" -> "This sign-in method is turned off for the app."
    "INVALID_IDP_RESPONSE" -> "Google sign-in could not be verified. Try again."
    else -> "Sign-in failed. Try again."
}

const val MIN_PASSWORD = 8

fun emailError(email: String): String? =
    if (Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(email.trim())) null else "Enter a valid email address."

/** Checked only when creating an account; sign-in leaves the decision to Firebase. */
fun newPasswordError(password: String): String? = when {
    password.length < MIN_PASSWORD -> "Use at least $MIN_PASSWORD characters."
    password.none(Char::isLetter) || password.none(Char::isDigit) -> "Use both letters and numbers."
    else -> null
}

/** Remembers who signed in, without any token, so the app opens offline after the first sign-in. */
class AccountStore(private val kv: KeyValue) {
    fun load(): Account? = kv.get("account")?.let {
        runCatching {
            val j = JSONObject(it)
            Account(j.getString("uid"), j.str("email"), j.str("displayName"), j.getString("provider"))
        }.getOrNull()
    }

    fun save(a: Account) = kv.put("account", JSONObject().put("uid", a.uid).put("email", a.email ?: JSONObject.NULL)
        .put("displayName", a.displayName ?: JSONObject.NULL).put("provider", a.provider).toString())

    fun clear() = kv.put("account", null)
}
