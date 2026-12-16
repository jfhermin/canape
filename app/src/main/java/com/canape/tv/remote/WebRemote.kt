package com.canape.tv.remote

import com.canape.tv.AppViewModel
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.SecureRandom

/**
 * Petite page web servie par la TV, pour taper au clavier du téléphone :
 * recherche, ajout de playlist, sauvegarde et restauration des réglages.
 *
 * Sécurité :
 *  - réservée au réseau local (adresses privées uniquement) ;
 *  - un code à 6 chiffres affiché sur la TV doit être saisi une fois (cookie de session aléatoire) ;
 *  - 5 codes faux = blocage 2 minutes ;
 *  - les appels API exigent un en-tête personnalisé (protection contre les requêtes d'un autre site) ;
 *  - corps de requête limité à 1 Mo ; aucun identifiant n'est jamais renvoyé par le serveur.
 */
class WebRemote(private val vm: AppViewModel, private val scope: CoroutineScope) : NanoHTTPD(PORT) {

    private val random = SecureRandom()
    val code: String = (100_000 + random.nextInt(900_000)).toString()
    private val sessions = mutableSetOf<String>()
    private var failures = 0
    private var blockedUntil = 0L
    private val json = Json { ignoreUnknownKeys = true }

    fun address(): String {
        val ip = lanAddress() ?: return "Wi-Fi introuvable · code $code"
        return "http://$ip:$PORT · code $code"
    }

    override fun serve(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val remote = runCatching { InetAddress.getByName(session.remoteIpAddress) }.getOrNull()
        if (remote == null || !(remote.isSiteLocalAddress || remote.isLoopbackAddress || remote.isLinkLocalAddress)) {
            return text(NanoHTTPD.Response.Status.FORBIDDEN, "Réservé au réseau local")
        }
        val uri = session.uri
        if (uri == "/" && session.method == NanoHTTPD.Method.GET) return html(PAGE)
        if (uri == "/pair" && session.method == NanoHTTPD.Method.POST) return pair(session)

        val token = session.cookies.read("canape")
        if (token == null || synchronized(sessions) { token !in sessions }) return text(NanoHTTPD.Response.Status.UNAUTHORIZED, "Code requis")
        if (session.method == NanoHTTPD.Method.POST && session.headers["x-canape"] != "1") return text(NanoHTTPD.Response.Status.FORBIDDEN, "Refusé")

        return try {
            when {
                uri == "/api/ping" -> text(NanoHTTPD.Response.Status.OK, "OK")
                uri == "/api/search" && session.method == NanoHTTPD.Method.POST -> {
                    val q = body(session).str("q").take(100)
                    scope.launch(Dispatchers.Main) { vm.remoteSearch(q) }
                    text(NanoHTTPD.Response.Status.OK, "Recherche lancée sur la TV")
                }
                uri == "/api/playlist" && session.method == NanoHTTPD.Method.POST -> {
                    val b = body(session)
                    val server = b.str("server"); val user = b.str("username"); val pass = b.str("password")
                    if (server.isBlank() || user.isBlank() || pass.isBlank()) return text(NanoHTTPD.Response.Status.BAD_REQUEST, "Champs manquants")
                    scope.launch(Dispatchers.Main) { vm.login(server, user, pass) }
                    text(NanoHTTPD.Response.Status.OK, "Connexion en cours : regardez la TV")
                }
                uri == "/api/backup" && session.method == NanoHTTPD.Method.GET -> {
                    val data = runBlocking(Dispatchers.Main) { vm.exportBackup() }
                    newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/json", data).apply {
                        addHeader("Content-Disposition", "attachment; filename=\"canape-sauvegarde.json\"")
                        addHeader("Cache-Control", "no-store")
                    }
                }
                uri == "/api/restore" && session.method == NanoHTTPD.Method.POST -> {
                    val raw = rawBody(session)
                    val r = runBlocking(Dispatchers.Main) { vm.importBackup(raw) }
                    if (r.isSuccess) text(NanoHTTPD.Response.Status.OK, "Réglages restaurés")
                    else text(NanoHTTPD.Response.Status.BAD_REQUEST, "Fichier refusé : ce n'est pas une sauvegarde Canapé valide")
                }
                else -> text(NanoHTTPD.Response.Status.NOT_FOUND, "Introuvable")
            }
        } catch (e: TooLarge) {
            text(NanoHTTPD.Response.Status.BAD_REQUEST, "Fichier trop gros")
        } catch (e: Exception) {
            text(NanoHTTPD.Response.Status.BAD_REQUEST, "Requête invalide")
        }
    }

    private fun pair(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (now < blockedUntil) return text(NanoHTTPD.Response.Status.FORBIDDEN, "Trop d'essais, patientez 2 minutes")
        }
        val given = runCatching { body(session).str("code") }.getOrDefault("")
        synchronized(this) {
            if (!java.security.MessageDigest.isEqual(given.toByteArray(), code.toByteArray())) {
                failures++
                if (failures >= 5) { failures = 0; blockedUntil = now + 120_000 }
                return text(NanoHTTPD.Response.Status.FORBIDDEN, "Code incorrect")
            }
            failures = 0
        }
        val bytes = ByteArray(24).also(random::nextBytes)
        val token = bytes.joinToString("") { "%02x".format(it) }
        synchronized(sessions) { sessions += token }
        return text(NanoHTTPD.Response.Status.OK, "OK").apply {
            addHeader("Set-Cookie", "canape=$token; Path=/; HttpOnly; SameSite=Strict")
        }
    }

    private class TooLarge : Exception()

    private fun rawBody(session: NanoHTTPD.IHTTPSession): String {
        val len = session.headers["content-length"]?.toIntOrNull() ?: throw IllegalArgumentException()
        if (len > MAX_BODY) throw TooLarge()
        val buf = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = session.inputStream.read(buf, read, len - read)
            if (n < 0) break
            read += n
        }
        return String(buf, 0, read, Charsets.UTF_8)
    }

    private fun body(session: NanoHTTPD.IHTTPSession): JsonObject = json.parseToJsonElement(rawBody(session)) as JsonObject

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.content?.trim().orEmpty()

    private fun text(status: NanoHTTPD.Response.Status, msg: String) =
        newFixedLengthResponse(status, "text/plain; charset=utf-8", msg)

    private fun html(page: String) = newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "text/html; charset=utf-8", page).apply {
        addHeader("Cache-Control", "no-store")
        addHeader("X-Frame-Options", "DENY")
        addHeader("Content-Security-Policy", "default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'")
    }

    companion object {
        const val PORT = 8686
        private const val MAX_BODY = 1_000_000

        fun lanAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()

        private val PAGE = """
<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Canapé · télécommande</title>
<style>
body{margin:0;font-family:-apple-system,system-ui,sans-serif;background:#0D0E13;color:#F2F2F5}
header{padding:18px 20px;background:linear-gradient(90deg,#FFB347,#FF5E3A);color:#1a0d05;font-weight:700;font-size:20px}
section{margin:14px;padding:16px;background:#181A22;border-radius:14px}
h2{margin:0 0 10px;font-size:16px;color:#FFB37A}
input{width:100%;box-sizing:border-box;padding:12px;margin:6px 0;border-radius:10px;border:1px solid #333645;background:#252834;color:#fff;font-size:16px}
button{width:100%;padding:12px;margin-top:6px;border:0;border-radius:10px;background:#FF7A3D;color:#1a0d05;font-weight:700;font-size:16px}
a.btn{display:block;text-align:center;padding:12px;border-radius:10px;background:#252834;color:#fff;text-decoration:none;margin-top:6px}
.msg{min-height:20px;color:#9AA0B4;font-size:14px;margin-top:8px}
.hide{display:none}
small{color:#9AA0B4}
</style></head><body>
<header>🛋️ Canapé · télécommande</header>
<section id="pair"><h2>Code affiché sur la TV</h2>
<input id="code" inputmode="numeric" maxlength="6" placeholder="6 chiffres">
<button onclick="pair()">Se connecter</button><div class="msg" id="pm"></div></section>
<div id="app" class="hide">
<section><h2>Rechercher sur la TV</h2>
<input id="q" placeholder="Chaîne, émission, film, série…" enterkeyhint="search">
<button onclick="call('/api/search',{q:v('q')},'sm')">Rechercher</button><div class="msg" id="sm"></div></section>
<section><h2>Ajouter une playlist</h2>
<input id="srv" placeholder="Adresse du serveur (http://…)" autocapitalize="off" autocorrect="off">
<input id="usr" placeholder="Identifiant" autocapitalize="off" autocorrect="off">
<input id="pwd" type="password" placeholder="Mot de passe">
<button onclick="call('/api/playlist',{server:v('srv'),username:v('usr'),password:v('pwd')},'lm');document.getElementById('pwd').value=''">Ajouter sur la TV</button>
<div class="msg" id="lm"></div><small>Envoyé uniquement sur votre réseau Wi-Fi, directement à la TV.</small></section>
<section><h2>Sauvegarde des réglages</h2>
<small>Favoris, catégories, rappels et reprises. Aucun mot de passe dedans.</small>
<a class="btn" href="/api/backup">Télécharger la sauvegarde</a>
<input id="file" type="file" accept=".json,application/json">
<button onclick="restore()">Restaurer ce fichier</button><div class="msg" id="rm"></div></section>
</div>
<script>
function v(id){return document.getElementById(id).value}
function show(){document.getElementById('pair').classList.add('hide');document.getElementById('app').classList.remove('hide')}
async function post(url,body){const r=await fetch(url,{method:'POST',headers:{'Content-Type':'application/json','X-Canape':'1'},body:body,credentials:'same-origin'});return [r.ok,await r.text()]}
async function pair(){const [ok,t]=await post('/pair',JSON.stringify({code:v('code')}));if(ok)show();else document.getElementById('pm').textContent=t}
async function call(url,obj,m){const [ok,t]=await post(url,JSON.stringify(obj));document.getElementById(m).textContent=t}
async function restore(){const f=document.getElementById('file').files[0];if(!f)return;const [ok,t]=await post('/api/restore',await f.text());document.getElementById('rm').textContent=t}
fetch('/api/ping').then(r=>{if(r.ok)show()})
document.getElementById('q').addEventListener('keydown',e=>{if(e.key==='Enter')call('/api/search',{q:v('q')},'sm')})
</script></body></html>
"""
    }
}
