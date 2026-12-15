package com.xenonlm.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Tokens are encrypted with a key that lives in the Android Keystore, so the saved session is useless if the file is copied off the phone. */
private object Vault {
    private const val ALIAS = "xenon_session"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return g.generateKey()
    }
    fun seal(plain: String): String { val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key()); return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(c.doFinal(plain.toByteArray()), Base64.NO_WRAP) }
    fun open(s: String): String? = try {
        val (iv, ct) = s.split(":"); val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))); String(c.doFinal(Base64.decode(ct, Base64.NO_WRAP)))
    } catch (_: Throwable) { null }
}

class AuthErr(message: String) : Exception(message)

object Session {
    private lateinit var ctx: Context
    private val prefs get() = ctx.getSharedPreferences("xenon_session", Context.MODE_PRIVATE)
    var access: String? = null; private set
    private var refresh: String? = null
    private var expiresAt = 0L
    var userId: String? = null; private set
    var email: String? = null; private set
    val signedIn get() = refresh != null

    fun init(c: Context) {
        ctx = c.applicationContext
        val raw = prefs.getString("s", null) ?: return
        val j = try { JSONObject(if (raw.startsWith("p:")) raw.substring(2) else Vault.open(raw.removePrefix("e:")) ?: return) } catch (_: Throwable) { return }
        access = j.optString("a"); refresh = j.optString("r"); expiresAt = j.optLong("e"); userId = j.optString("u"); email = j.optString("m")
    }
    private fun save() { val j = jsonOf("a" to access, "r" to refresh, "e" to expiresAt, "u" to userId, "m" to email).toString(); val v = try { "e:" + Vault.seal(j) } catch (_: Throwable) { "p:" + j }; prefs.edit().putString("s", v).apply() }
    private fun clear() { access = null; refresh = null; userId = null; email = null; expiresAt = 0; prefs.edit().clear().apply() }
    private fun headers(bearer: String? = null) = mutableMapOf("apikey" to Cfg.KEY, "Content-Type" to "application/json").also { if (bearer != null) it["Authorization"] = "Bearer $bearer" }

    private fun adopt(j: JSONObject) {
        access = j.getString("access_token"); refresh = j.getString("refresh_token")
        expiresAt = System.currentTimeMillis() / 1000 + j.optLong("expires_in", 3600) - 30
        j.optJSONObject("user")?.let { userId = it.optString("id"); email = it.optString("email") }
        save()
    }
    private fun friendly(r: Http.Res): String {
        val m = try { JSONObject(r.body).let { it.optString("msg").ifEmpty { it.optString("error_description").ifEmpty { it.optString("message") } } } } catch (_: Throwable) { "" }
        return when {
            m.contains("Invalid login", true) -> L("Wrong email or password.")
            m.contains("already", true) -> L("That email already has an account.")
            m.contains("password", true) && m.contains("characters", true) -> L("Use a password with at least 6 characters.")
            m.contains("rate", true) || r.code == 429 -> L("Too many tries. Wait a minute and try again.")
            m.contains("confirm", true) -> L("Check your email to confirm the account, then sign in.")
            m.isNotEmpty() -> m.replaceFirstChar { it.uppercase() }
            else -> L("Something went wrong. Try again.")
        }
    }

    /** blocking: call from Bg */
    fun signIn(email: String, password: String) {
        val r = try { Http.call("POST", "${Cfg.SUPA}/auth/v1/token?grant_type=password", headers(), jsonOf("email" to email, "password" to password).toString().toByteArray()) } catch (_: Throwable) { throw AuthErr("Can't reach Xenon. Check your connection.") }
        if (r.code != 200) throw AuthErr(friendly(r)); adopt(JSONObject(r.body))
    }
    fun signUp(email: String, password: String, data: JSONObject? = null) {
        val b = jsonOf("email" to email, "password" to password); if (data != null) b.put("data", data)
        val r = try { Http.call("POST", "${Cfg.SUPA}/auth/v1/signup", headers(), b.toString().toByteArray()) } catch (_: Throwable) { throw AuthErr("Can't reach Xenon. Check your connection.") }
        if (r.code !in 200..299) throw AuthErr(friendly(r))
        val j = JSONObject(r.body); if (j.has("access_token")) adopt(j) else throw AuthErr(L("Check your email to confirm the account, then sign in."))
    }
    /** blocking; true when the server answered, whatever the answer, so nobody can tell which emails have accounts */
    fun recover(email: String): Boolean {
        val q = java.net.URLEncoder.encode("${Cfg.SITE}/app", "UTF-8")
        return try { Http.call("POST", "${Cfg.SUPA}/auth/v1/recover?redirect_to=$q", headers(), jsonOf("email" to email).toString().toByteArray()); true } catch (_: Throwable) { false }
    }
    /** a valid access token, refreshed when it is about to expire; blocking */
    @Synchronized fun token(): String {
        val a = access; val rf = refresh ?: throw AuthErr(L("Signed out."))
        if (a != null && System.currentTimeMillis() / 1000 < expiresAt) return a
        val r = try { Http.call("POST", "${Cfg.SUPA}/auth/v1/token?grant_type=refresh_token", headers(), jsonOf("refresh_token" to rf).toString().toByteArray()) } catch (e: Throwable) { if (a != null) return a; throw e }
        if (r.code == 400 || r.code == 401) { clear(); throw AuthErr(L("Your session ended. Sign in again.")) }
        if (r.code != 200) { if (a != null) return a; throw AuthErr(L("Can't reach Xenon.")) }
        adopt(JSONObject(r.body)); return access!!
    }
    fun signOut() { val a = access; clear(); if (a != null) Bg.stream { try { Http.call("POST", "${Cfg.SUPA}/auth/v1/logout?scope=local", headers(a)) } catch (_: Throwable) {} } }
    /** the password check for sign-out / delete-account confirmation */
    fun verifyPassword(password: String): Boolean {
        val m = email ?: return false
        return try { Http.call("POST", "${Cfg.SUPA}/auth/v1/token?grant_type=password", headers(), jsonOf("email" to m, "password" to password).toString().toByteArray()).code == 200 } catch (_: Throwable) { false }
    }
    fun wipeLocal() { clear() }
}
