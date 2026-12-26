package com.canape.tv.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

private val Context.dataStore by preferencesDataStore(name = "settings")

/** Une playlist Xtream enregistrée. Le mot de passe est chiffré par l'Android Keystore. */
@Serializable
data class Profile(
    val id: String,
    val name: String,
    val server: String,
    val username: String,
    val passwordEnc: String,
)

@Serializable
data class Reminder(
    val channelId: Int,
    val channelName: String,
    val title: String,
    val start: Long,
    val end: Long,
)

/** Réglages propres à une playlist (sauvegardables et restaurables). */
@Serializable
data class ProfilePrefs(
    val liveFormat: String = "ts",
    val lastChannelId: Int? = null,
    val favorites: List<Int> = emptyList(),
    val hiddenCategories: Set<String> = emptySet(),   // « live:12 », « vod:3 », « series:8 »
    val lockedCategories: Set<String> = emptySet(),
    val pinnedCategories: List<String> = emptyList(), // catégories remontées en tête, dans l'ordre
    val reminders: List<Reminder> = emptyList(),
    val watchStats: Map<String, Int> = emptyMap(),    // « idChaîne@heure » → nombre de visionnages
    val failedChannels: Map<Int, Long> = emptyMap(),  // idChaîne → dernier échec (s)
    val recentSearches: List<String> = emptyList(),
    val languages: Set<String> = emptySet(),          // codes cochés (« FR », « PL ») ; vide = tout montrer
    val showUntagged: Boolean = true,                 // contenus dont la langue n'est pas indiquée
    val splitEnglish: Boolean = false,                // EN, UK et US séparés plutôt que réunis sous « Anglais »
) {
    val langChoice get() = LangChoice(languages, showUntagged, splitEnglish)
}

/** Réglages communs à toutes les playlists. */
@Serializable
data class GlobalPrefs(
    val pinHash: String? = null,
    val lockAdult: Boolean = true,
    val previewOnHover: Boolean = true,
    val webRemote: Boolean = false,
    val hideFailedChannels: Boolean = false,
    val startOnTv: Boolean = false,                   // au lancement : liste des chaînes plutôt que l'accueil
)

class SettingsStore(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val kProfiles = stringPreferencesKey("profiles")
    private val kActive = stringPreferencesKey("active_profile")
    private val kGlobal = stringPreferencesKey("global_prefs")
    private fun kPrefs(id: String) = stringPreferencesKey("prefs:$id")

    // Anciennes clés (v0.1 à v0.4, une seule playlist)
    private val kOldServer = stringPreferencesKey("server")
    private val kOldUser = stringPreferencesKey("username")
    private val kOldPass = stringPreferencesKey("password_enc")

    private suspend fun prefs(): Preferences = context.dataStore.data.first()

    /** Reprend la playlist unique des versions précédentes. */
    suspend fun migrate() {
        val p = prefs()
        if (p[kProfiles] != null) return
        val server = p[kOldServer] ?: return
        val user = p[kOldUser] ?: return
        val pass = p[kOldPass] ?: return
        val profile = Profile("p1", hostName(server), server, user, pass)
        context.dataStore.edit {
            it[kProfiles] = json.encodeToString(listOf(profile))
            it[kActive] = "p1"
            it.remove(kOldServer); it.remove(kOldUser); it.remove(kOldPass)
        }
    }

    suspend fun profiles(): List<Profile> =
        prefs()[kProfiles]?.let { runCatching { json.decodeFromString<List<Profile>>(it) }.getOrNull() }.orEmpty()

    suspend fun activeProfileId(): String? = prefs()[kActive]
    suspend fun setActive(id: String) { context.dataStore.edit { it[kActive] = id } }

    /** Le Keystore est lent sur Fire TV : jamais sur le fil d'affichage. */
    suspend fun credentials(p: Profile): Credentials? = withContext(Dispatchers.IO) {
        SecureStore.decrypt(p.passwordEnc)?.let { Credentials(p.server, p.username, it) }
    }

    suspend fun addProfile(c: Credentials, name: String? = null): Profile {
        val list = profiles()
        // Même serveur et même identifiant : on met simplement à jour le mot de passe.
        val existing = list.firstOrNull { it.server == c.server && it.username == c.username }
        val id = existing?.id ?: "p${(list.mapNotNull { it.id.removePrefix("p").toIntOrNull() }.maxOrNull() ?: 0) + 1}"
        val profile = Profile(id, name ?: existing?.name ?: hostName(c.server), c.server, c.username, withContext(Dispatchers.IO) { SecureStore.encrypt(c.password) })
        val next = list.filterNot { it.id == id } + profile
        context.dataStore.edit { it[kProfiles] = json.encodeToString(next); it[kActive] = id }
        return profile
    }

    suspend fun renameProfile(id: String, name: String) {
        val next = profiles().map { if (it.id == id) it.copy(name = name) else it }
        context.dataStore.edit { it[kProfiles] = json.encodeToString(next) }
    }

    suspend fun removeProfile(id: String) {
        val next = profiles().filterNot { it.id == id }
        context.dataStore.edit {
            it[kProfiles] = json.encodeToString(next)
            it.remove(kPrefs(id))
            if (it[kActive] == id) { val first = next.firstOrNull(); if (first != null) it[kActive] = first.id else it.remove(kActive) }
        }
    }

    suspend fun profilePrefs(id: String): ProfilePrefs =
        prefs()[kPrefs(id)]?.let { runCatching { json.decodeFromString<ProfilePrefs>(it) }.getOrNull() } ?: ProfilePrefs()

    suspend fun saveProfilePrefs(id: String, p: ProfilePrefs) {
        val text = withContext(Dispatchers.IO) { json.encodeToString(p) }
        context.dataStore.edit { it[kPrefs(id)] = text }
    }

    suspend fun globalPrefs(): GlobalPrefs =
        prefs()[kGlobal]?.let { runCatching { json.decodeFromString<GlobalPrefs>(it) }.getOrNull() } ?: GlobalPrefs()

    suspend fun saveGlobalPrefs(g: GlobalPrefs) { context.dataStore.edit { it[kGlobal] = json.encodeToString(g) } }

    companion object {
        fun hostName(server: String): String =
            server.substringAfter("://").substringBefore("/").substringBefore(":").ifEmpty { "Playlist" }

        /** Empreinte du code parental (jamais stocké en clair). */
        fun hashPin(pin: String): String =
            MessageDigest.getInstance("SHA-256").digest("canape-pin:$pin".toByteArray())
                .joinToString("") { "%02x".format(it) }
    }
}
