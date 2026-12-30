package ru.ramors.vpn.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object VpnDefaults {
    const val SERVER = "ramors-vpn.duckdns.org:8443"
    const val DNS_SERVER = "192.168.31.55"
    val DNS_DOMAINS = listOf("ramors.ru", "metsukidev.ru")
    const val DESK_URL = "https://desk.ramors.ru"
    const val GROUP_TEAM = "team"
    const val GROUP_ADMINS = "admins"
}

/**
 * Stores non-sensitive settings in SharedPreferences and encrypts the optional
 * saved password using Android Keystore (AES-256-GCM).
 * 2FA OTP codes are NEVER written to disk.
 */
class VpnPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("ramors_vpn_prefs", Context.MODE_PRIVATE)

    var server: String
        get() = prefs.getString("server", VpnDefaults.SERVER)?.trim().orEmpty()
            .ifBlank { VpnDefaults.SERVER }
        set(value) = prefs.edit().putString("server", value.trim().ifBlank { VpnDefaults.SERVER }).apply()

    var dnsServer: String
        get() = prefs.getString("dns_server", VpnDefaults.DNS_SERVER)?.trim().orEmpty()
            .ifBlank { VpnDefaults.DNS_SERVER }
        set(value) = prefs.edit().putString("dns_server", value.trim().ifBlank { VpnDefaults.DNS_SERVER }).apply()

    var group: String
        get() = when (prefs.getString("group", VpnDefaults.GROUP_TEAM)) {
            VpnDefaults.GROUP_ADMINS -> VpnDefaults.GROUP_ADMINS
            else -> VpnDefaults.GROUP_TEAM
        }
        set(value) = prefs.edit().putString(
            "group",
            if (value == VpnDefaults.GROUP_ADMINS) VpnDefaults.GROUP_ADMINS else VpnDefaults.GROUP_TEAM
        ).apply()

    var rememberCredentials: Boolean
        get() = prefs.getBoolean("remember_creds", true)
        set(value) = prefs.edit().putBoolean("remember_creds", value).apply()

    fun getUsername(group: String): String =
        prefs.getString("user_$group", "") ?: ""

    fun setUsername(group: String, username: String) {
        prefs.edit().putString("user_$group", username.trim()).apply()
    }

    fun getPassword(group: String): String {
        val blob = prefs.getString("pwd_enc_$group", null) ?: return ""
        return runCatching { decrypt(blob) }.getOrDefault("")
    }

    fun setPassword(group: String, password: String) {
        if (password.isEmpty()) {
            prefs.edit().remove("pwd_enc_$group").apply()
            return
        }
        val enc = runCatching { encrypt(password) }.getOrNull()
        if (enc != null) {
            prefs.edit().putString("pwd_enc_$group", enc).apply()
        }
    }

    fun clearPassword(group: String) {
        prefs.edit().remove("pwd_enc_$group").apply()
    }

    fun isCertTrusted(host: String, hash: String): Boolean {
        if (hash.isBlank()) return false
        return prefs.getString("cert_${host.lowercase()}", null) == hash
    }

    fun trustCert(host: String, hash: String) {
        prefs.edit().putString("cert_${host.lowercase()}", hash).apply()
    }

    fun clearTrustedCerts() {
        val ed = prefs.edit()
        prefs.all.keys.filter { it.startsWith("cert_") }.forEach { ed.remove(it) }
        ed.apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(1 + iv.size + ct.size)
        packed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, packed, 1, iv.size)
        System.arraycopy(ct, 0, packed, 1 + iv.size, ct.size)
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLen = packed[0].toInt() and 0xFF
        val iv = packed.copyOfRange(1, 1 + ivLen)
        val ct = packed.copyOfRange(1 + ivLen, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "ramors_vpn_pwd_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
