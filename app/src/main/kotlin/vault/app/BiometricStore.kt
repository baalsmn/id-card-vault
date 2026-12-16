package vault.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps a copy of the data key encrypted by a hardware-backed key that needs a fingerprint for every use. */
class BiometricStore(context: Context) {
    private val file = File(context.filesDir, "bio.bin")
    private val alias = "vault-biometric"
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    val available = BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    fun enabled() = file.isFile && keyStore.containsAlias(alias)

    fun disable() {
        file.delete()
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }

    fun enable(activity: FragmentActivity, dek: ByteArray, done: (String) -> Unit) {
        try {
            disable()
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                    .setInvalidatedByBiometricEnrollment(true)
                    .build()
            )
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, gen.generateKey()) }
            prompt(activity, cipher, onFail = { dek.fill(0); done(it) }) { c ->
                file.writeBytes(c.iv + c.doFinal(dek))
                dek.fill(0)
                done("Fingerprint unlock is on")
            }
        } catch (e: Exception) {
            dek.fill(0)
            done("Could not set up fingerprint unlock")
        }
    }

    fun unlock(activity: FragmentActivity, onFail: (String) -> Unit, onKey: (ByteArray) -> Unit) {
        try {
            val data = file.readBytes()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, keyStore.getKey(alias, null) as SecretKey, GCMParameterSpec(128, data, 0, 12))
            }
            prompt(activity, cipher, onFail, "Use passphrase") { onKey(it.doFinal(data, 12, data.size - 12)) }
        } catch (e: Exception) {
            disable() // fingerprints changed, or the key is gone
            onFail("Fingerprint unlock was reset. Use your passphrase.")
        }
    }

    private fun prompt(
        activity: FragmentActivity, cipher: Cipher, onFail: (String) -> Unit, negative: String = "Cancel", onOk: (Cipher) -> Unit,
    ) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationError(code: Int, message: CharSequence) =
                // Closing the prompt on purpose is not an error: report it as an empty message.
                onFail(if (code in QUIET) "" else message.toString())
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                try {
                    onOk(result.cryptoObject!!.cipher!!)
                } catch (e: Exception) {
                    onFail("Fingerprint unlock failed")
                }
            }
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("ID Vault")
            .setAllowedAuthenticators(BIOMETRIC_STRONG)
            .setNegativeButtonText(negative)
            .build()
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
            .authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    private companion object {
        val QUIET = setOf(
            BiometricPrompt.ERROR_NEGATIVE_BUTTON, BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_CANCELED,
        )
    }
}
