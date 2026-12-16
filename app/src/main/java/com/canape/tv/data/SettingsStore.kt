package com.canape.tv.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.dataStore by preferencesDataStore(name = "settings")

/**
 * Identifiants et réglages, dans l'espace privé de l'app (exclu des sauvegardes).
 * Le mot de passe est en plus chiffré par l'Android Keystore.
 */
class SettingsStore(private val context: Context) {
    private val kServer = stringPreferencesKey("server")
    private val kUser = stringPreferencesKey("username")
    private val kPassEnc = stringPreferencesKey("password_enc")
    private val kFormat = stringPreferencesKey("live_format")
    private val kLastChannel = intPreferencesKey("last_channel_id")
    private val kFavorites = stringSetPreferencesKey("favorites")

    suspend fun credentials(): Credentials? {
        val p = context.dataStore.data.first()
        val server = p[kServer] ?: return null
        val user = p[kUser] ?: return null
        val pass = p[kPassEnc]?.let(SecureStore::decrypt) ?: return null
        return Credentials(server, user, pass)
    }

    suspend fun saveCredentials(c: Credentials) {
        val enc = SecureStore.encrypt(c.password)
        context.dataStore.edit {
            it[kServer] = c.server; it[kUser] = c.username; it[kPassEnc] = enc
        }
    }

    suspend fun liveFormat(): String = context.dataStore.data.first()[kFormat] ?: "ts"
    suspend fun setLiveFormat(format: String) { context.dataStore.edit { it[kFormat] = format } }

    suspend fun lastChannelId(): Int? = context.dataStore.data.first()[kLastChannel]
    suspend fun setLastChannelId(id: Int) { context.dataStore.edit { it[kLastChannel] = id } }

    suspend fun favorites(): Set<Int> =
        context.dataStore.data.first()[kFavorites].orEmpty().mapNotNull { it.toIntOrNull() }.toSet()
    suspend fun setFavorites(ids: Set<Int>) {
        context.dataStore.edit { it[kFavorites] = ids.map(Int::toString).toSet() }
    }

    suspend fun clear() { context.dataStore.edit { it.clear() } }
}
