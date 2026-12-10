package com.example.qdl.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.qdl.model.AppLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Locale

private val Context.qdlDataStore by preferencesDataStore(name = "qdl_settings")

data class UserSettings(
    val language: AppLanguage = defaultSystemLanguage(),
    val autoVerifySha256: Boolean = true,
    val autoBackupCritical: Boolean = true,
    val preferredStorage: String = "ufs",
    val probeSaharaIds: Boolean = true,
    val maxPayloadKb: Int = 1024,
    val darkTheme: Boolean = true,
    val dryRunMode: Boolean = false
) {
    companion object {
        fun defaultSystemLanguage(): AppLanguage {
            val loc = Locale.getDefault()
            val lang = loc.language.lowercase()
            val country = loc.country.uppercase()
            return when {
                lang == "zh" && (country == "TW" || country == "HK" || country == "MO") -> AppLanguage.TRADITIONAL_CHINESE
                lang == "zh" -> AppLanguage.SIMPLIFIED_CHINESE
                lang == "ja" -> AppLanguage.JAPANESE
                lang == "ko" -> AppLanguage.KOREAN
                lang == "es" -> AppLanguage.SPANISH
                lang == "ru" -> AppLanguage.RUSSIAN
                lang == "de" -> AppLanguage.GERMAN
                else -> AppLanguage.ENGLISH
            }
        }
    }
}

class SettingsRepository(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language_code")
        val AUTO_VERIFY = booleanPreferencesKey("auto_verify_sha256")
        val AUTO_BACKUP = booleanPreferencesKey("auto_backup_critical")
        val STORAGE = stringPreferencesKey("preferred_storage")
        val PROBE_IDS = booleanPreferencesKey("probe_sahara_ids")
        val PAYLOAD_KB = intPreferencesKey("max_payload_kb")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val DRY_RUN = booleanPreferencesKey("dry_run_mode")
    }

    val settings: Flow<UserSettings> = context.qdlDataStore.data.map { prefs ->
        val defaultLang = UserSettings.defaultSystemLanguage()
        val langCode = prefs[Keys.LANGUAGE]
        val lang = AppLanguage.entries.firstOrNull { it.code == langCode } ?: defaultLang
        UserSettings(
            language = lang,
            autoVerifySha256 = prefs[Keys.AUTO_VERIFY] ?: true,
            autoBackupCritical = prefs[Keys.AUTO_BACKUP] ?: true,
            preferredStorage = prefs[Keys.STORAGE] ?: "ufs",
            probeSaharaIds = prefs[Keys.PROBE_IDS] ?: true,
            maxPayloadKb = prefs[Keys.PAYLOAD_KB] ?: 1024,
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            dryRunMode = prefs[Keys.DRY_RUN] ?: false
        )
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.qdlDataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    suspend fun setAutoVerify(enabled: Boolean) {
        context.qdlDataStore.edit { it[Keys.AUTO_VERIFY] = enabled }
    }

    suspend fun setAutoBackup(enabled: Boolean) {
        context.qdlDataStore.edit { it[Keys.AUTO_BACKUP] = enabled }
    }

    suspend fun setPreferredStorage(storage: String) {
        context.qdlDataStore.edit { it[Keys.STORAGE] = storage }
    }

    suspend fun setProbeSaharaIds(enabled: Boolean) {
        context.qdlDataStore.edit { it[Keys.PROBE_IDS] = enabled }
    }

    suspend fun setMaxPayloadKb(kb: Int) {
        context.qdlDataStore.edit { it[Keys.PAYLOAD_KB] = kb }
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.qdlDataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setDryRunMode(enabled: Boolean) {
        context.qdlDataStore.edit { it[Keys.DRY_RUN] = enabled }
    }
}
