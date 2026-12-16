package com.canape.tv.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.dataStore by preferencesDataStore(name = "settings")

/** Identifiants et réglages, stockés dans l'espace privé de l'application. */
class SettingsStore(private val context: Context) {
    private val kServer = stringPreferencesKey("server")
    private val kUser = stringPreferencesKey("username")
    private val kPass = stringPreferencesKey("password")
    private val kFormat = stringPreferencesKey("live_format")

    suspend fun credentials(): Credentials? {
        val p = context.dataStore.data.first()
        val server = p[kServer] ?: return null
        val user = p[kUser] ?: return null
        val pass = p[kPass] ?: return null
        return Credentials(server, user, pass)
    }

    suspend fun saveCredentials(c: Credentials) {
        context.dataStore.edit {
            it[kServer] = c.server; it[kUser] = c.username; it[kPass] = c.password
        }
    }

    suspend fun liveFormat(): String = context.dataStore.data.first()[kFormat] ?: "ts"

    suspend fun setLiveFormat(format: String) {
        context.dataStore.edit { it[kFormat] = format }
    }

    suspend fun clear() {
        context.dataStore.edit { it.clear() }
    }
}
