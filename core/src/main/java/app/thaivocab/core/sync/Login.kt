package app.thaivocab.core.sync

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Signs in and keeps the login. The refresh token is saved in the same settings as in the
 * other apps (SupabaseConfig); the short-lived access token is kept in memory only.
 */
class Login private constructor(context: Context) {
    val config = SupabaseConfig.get(context)
    private val lock = Mutex()
    private var accessToken: String? = null
    private var accessUntil = 0L

    val api get() = config.state.value.let { SupabaseApi(it.url, it.apiKey) }

    /** Returns an error message, or null after a successful login. */
    suspend fun signIn(email: String, password: String): String? = withContext(Dispatchers.IO) {
        try {
            val s = api.signIn(email.trim(), password)
            lock.withLock { keep(s) }
            config.save {
                putString("email", email.trim())
                putString("user_id", s.userId)
                putString("refresh_token", s.refreshToken)
                remove("last_error")
            }
            null
        } catch (e: HttpException) {
            if (e.code == 400) "Wrong email or password." else e.message
        } catch (e: java.io.IOException) {
            "No internet connection."
        }
    }

    fun signOut() {
        accessToken = null
        config.save { remove("refresh_token"); remove("user_id") }
    }

    /** Removes the access token from memory. The next call of [token] gets a new one. */
    fun forget() { accessToken = null }

    private fun keep(s: SupabaseApi.Session) {
        accessToken = s.accessToken
        accessUntil = System.currentTimeMillis() + 45 * 60_000 // tokens last 60 minutes
        config.save { putString("refresh_token", s.refreshToken) }
    }

    /** A valid access token. Throws [NotLoggedIn] when no refresh token is saved or the server rejects it. */
    suspend fun token(): String = lock.withLock {
        accessToken?.takeIf { System.currentTimeMillis() < accessUntil }?.let { return it }
        val refresh = config.state.value.refreshToken ?: throw NotLoggedIn()
        val s = try {
            api.refresh(refresh)
        } catch (e: HttpException) {
            if (e.code in 400..401) { signOut(); throw NotLoggedIn() }
            throw e
        }
        keep(s)
        s.accessToken
    }

    class NotLoggedIn : Exception("Please log in again.")

    companion object {
        @Volatile private var instance: Login? = null
        fun get(context: Context): Login =
            instance ?: synchronized(this) { instance ?: Login(context.applicationContext).also { instance = it } }
    }
}
