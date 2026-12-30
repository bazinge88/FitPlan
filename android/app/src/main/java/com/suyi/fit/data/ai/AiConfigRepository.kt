package com.suyi.fit.data.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AiConfig(
    val enabled: Boolean = false,
    val baseUrl: String = "https://api.deepseek.com/v1",
    val modelName: String = "deepseek-chat",
    val trainingPreference: String = "",
    val hasApiKey: Boolean = false
) {
    fun normalizedBaseUrl(): String = baseUrl.trim().trimEnd('/')
}

/**
 * AI 配置与凭据仓库：
 * - AI 功能默认关闭；
 * - API Key 使用 Android Keystore AES-256-GCM 加密保存于独立私有 prefs（excluded from backup）；
 * - 绝不将明文密钥写入日志、Room 数据库或备份文件。
 */
class AiConfigRepository(
    context: Context,
    private val keyProvider: (() -> SecretKey?)? = null
) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<AiConfig> = _config.asStateFlow()

    fun updateSettings(
        enabled: Boolean = _config.value.enabled,
        baseUrl: String = _config.value.baseUrl,
        modelName: String = _config.value.modelName,
        trainingPreference: String = _config.value.trainingPreference,
        newApiKey: String? = null
    ) {
        val cleanUrl = baseUrl.trim().trimEnd('/').ifBlank { "https://api.deepseek.com/v1" }
        val previous = config.value
        require(!previous.hasApiKey || cleanUrl == previous.normalizedBaseUrl() || !newApiKey.isNullOrBlank()) {
            "更换接口地址时请重新输入对应的 API Key"
        }
        val editor = prefs.edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_BASE_URL, cleanUrl)
            .putString(KEY_MODEL_NAME, modelName.trim())
            .putString(KEY_PREFERENCE, trainingPreference.trim().take(500))

        // 地址与密钥必须一起保存，写入失败时保留原来的整份配置。
        if (!newApiKey.isNullOrBlank()) {
            val encrypted = encrypt(newApiKey.trim()) ?: error("无法加密保存 API Key，请解锁设备后重试")
            editor.putString(KEY_API_CIPHER, encrypted.first).putString(KEY_API_IV, encrypted.second)
        }
        editor.apply()
        _config.value = loadConfig()
    }

    fun clearApiKey() {
        prefs.edit().remove(KEY_API_CIPHER).remove(KEY_API_IV).apply()
        _config.value = loadConfig()
    }

    fun readApiKey(): String? {
        val cipherB64 = prefs.getString(KEY_API_CIPHER, null) ?: return null
        val ivB64 = prefs.getString(KEY_API_IV, null) ?: return null
        return decrypt(cipherB64, ivB64)?.takeIf { it.isNotBlank() }
    }

    private fun loadConfig(): AiConfig {
        val iv = prefs.getString(KEY_API_IV, null)
        val hasKey = !prefs.getString(KEY_API_CIPHER, null).isNullOrBlank() && !iv.isNullOrBlank() && iv != FALLBACK_MARKER
        return AiConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            baseUrl = prefs.getString(KEY_BASE_URL, "https://api.deepseek.com/v1") ?: "https://api.deepseek.com/v1",
            modelName = prefs.getString(KEY_MODEL_NAME, "deepseek-chat") ?: "deepseek-chat",
            trainingPreference = prefs.getString(KEY_PREFERENCE, "") ?: "",
            hasApiKey = hasKey
        )
    }

    private fun getOrCreateSecretKey(): SecretKey? = runCatching {
        if (keyProvider != null) return@runCatching keyProvider.invoke()
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER).apply {
                init(spec)
            }.generateKey()
        }
    }.getOrNull()

    private fun encrypt(plain: String): Pair<String, String>? {
        val key = getOrCreateSecretKey()
        if (key != null) {
            return runCatching {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
                val cipherB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
                val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
                cipherB64 to ivB64
            }.getOrNull()
        }
        return null
    }

    private fun decrypt(cipherB64: String, ivB64: String): String? {
        if (ivB64 == FALLBACK_MARKER) return null
        val key = getOrCreateSecretKey() ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val plainBytes = cipher.doFinal(Base64.decode(cipherB64, Base64.NO_WRAP))
            String(plainBytes, Charsets.UTF_8)
        }.getOrNull()
    }

    private companion object {
        const val PREFS_NAME = "fit_ai_secure"
        const val KEY_ENABLED = "ai_enabled"
        const val KEY_BASE_URL = "ai_base_url"
        const val KEY_MODEL_NAME = "ai_model"
        const val KEY_PREFERENCE = "ai_preference"
        const val KEY_API_CIPHER = "ai_key_cipher"
        const val KEY_API_IV = "ai_key_iv"
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "fit_ai_api_key_v1"
        const val FALLBACK_MARKER = "test-fallback"
    }
}
