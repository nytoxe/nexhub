package app.jarvis.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Coffre des clés API. Chaque valeur est chiffrée en AES-256-GCM avec une clé
 * qui ne quitte jamais le Keystore matériel du téléphone. Rien n'est journalisé.
 */
class Secrets(context: Context) {
    private val prefs = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    private val _present = MutableStateFlow(prefs.all.keys.toSet())

    /** Noms des secrets enregistrés (jamais les valeurs), pour l'interface. */
    val present: StateFlow<Set<String>> = _present

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
    }

    @Synchronized
    fun set(name: String, value: String) {
        val clean = value.trim()
        if (clean.isEmpty()) {
            prefs.edit().remove(name).apply()
        } else {
            val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
            val data = cipher.iv + cipher.doFinal(clean.toByteArray())
            prefs.edit().putString(name, Base64.encodeToString(data, Base64.NO_WRAP)).apply()
        }
        _present.value = prefs.all.keys.toSet()
    }

    @Synchronized
    fun get(name: String): String? {
        val raw = prefs.getString(name, null) ?: return null
        return runCatching {
            val data = Base64.decode(raw, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV))
            String(cipher.doFinal(data, IV, data.size - IV))
        }.getOrNull()
    }

    companion object {
        private const val ALIAS = "jarvis_secrets"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val IV = 12
        const val DISCORD = "discord_bot"
        const val TAVILY = "tavily"
        const val ELEVENLABS = "elevenlabs"
        fun llm(provider: String) = "llm_$provider"
    }
}
