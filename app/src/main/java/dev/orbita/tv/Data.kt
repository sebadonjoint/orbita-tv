package dev.orbita.tv

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class Meteo(val luogo: String, val temp: Int, val codice: Int, val max: Int, val min: Int)

// =====================================================================
// Meteo per il launcher: scaricato direttamente dalla TV (Open-Meteo, senza chiave),
// così la home funziona anche quando il Mac è spento.
// =====================================================================

class Giorno(val data: String, val codice: Int, val max: Int, val min: Int)
class MeteoEsteso(val attuale: Meteo, val giorni: List<Giorno>)

class MeteoClient(private val onData: (MeteoEsteso) -> Unit) {
    companion object {
        const val LUOGO = "LECCE"
        const val LAT = 40.35
        const val LON = 18.17
        const val INTERVALLO_MS = 30 * 60_000L
    }

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var attivo = false
    private var ultimoOk = 0L

    private val tick = object : Runnable {
        override fun run() {
            scarica()
            // se fallisce riprova presto, altrimenti ogni mezz'ora
            if (attivo) ui.postDelayed(this, if (ultimoOk == 0L) 60_000 else INTERVALLO_MS)
        }
    }

    fun start() { if (!attivo) { attivo = true; ui.post(tick) } }
    fun stop() { attivo = false; ui.removeCallbacks(tick) }

    private fun scarica() {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$LAT&longitude=$LON" +
            "&current=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,temperature_2m_min" +
            "&timezone=auto&forecast_days=4"
        io.execute {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 8_000; c.readTimeout = 15_000
                val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                c.disconnect()
                val cur = j.getJSONObject("current")
                val d = j.getJSONObject("daily")
                val date = d.getJSONArray("time")
                val giorni = (0 until date.length()).map {
                    Giorno(date.getString(it), d.getJSONArray("weather_code").getInt(it),
                        Math.round(d.getJSONArray("temperature_2m_max").getDouble(it)).toInt(),
                        Math.round(d.getJSONArray("temperature_2m_min").getDouble(it)).toInt())
                }
                val m = MeteoEsteso(
                    Meteo(LUOGO, Math.round(cur.getDouble("temperature_2m")).toInt(), cur.getInt("weather_code"),
                        giorni[0].max, giorni[0].min),
                    giorni,
                )
                ultimoOk = System.currentTimeMillis()
                ui.post { if (attivo) onData(m) }
            } catch (_: Exception) {
                // nessuna rete: il widget resta sull'ultimo dato o mostra "in attesa"
            }
        }
    }
}

// =====================================================================
// Calcio: Serie A e Champions League dagli endpoint pubblici di ESPN
// (non ufficiali, senza chiave; se un giorno cambiano, il widget mostra "nessun dato")
// =====================================================================

enum class StatoPartita { PRIMA, LIVE, FINITA }

class Partita(
    val id: String,
    val lega: String,          // "SERIE A" o "CHAMPIONS"
    val casa: String,
    val ospite: String,
    val golCasa: Int?,
    val golOspite: Int?,
    val stato: StatoPartita,
    val dettaglio: String,     // minuto ("63'"), "HT", ecc.
    val inizio: Long,          // ms epoch
    val casaId: String = "",   // id ESPN delle squadre, per la classifica live
    val ospiteId: String = "",
)

/** Una riga della classifica di Serie A, già corretta con le partite in corso. */
class Squadra(
    val id: String,
    val nome: String,
    val pos: Int,              // posizione live
    val posUfficiale: Int,     // posizione prima delle partite in corso
    val punti: Int,
    val giocate: Int,
    val diff: Int,
    val inCampo: Boolean,      // sta giocando adesso
)

class CalcioClient(
    private val onData: (List<Partita>) -> Unit,
    private val onClassifica: (List<Squadra>) -> Unit = {},
) {
    private fun scaricaGiorno(codice: String, nome: String, data: String): List<Partita>? = try {
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mmX", Locale.US)
        val c = URL("https://site.api.espn.com/apis/site/v2/sports/soccer/$codice/scoreboard?dates=$data")
            .openConnection() as HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 15_000
        val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        c.disconnect()
        val ev = j.optJSONArray("events") ?: JSONArray()
        (0 until ev.length()).mapNotNull { k ->
            val e = ev.getJSONObject(k)
            val comp = e.getJSONArray("competitions").getJSONObject(0)
            val squadre = comp.getJSONArray("competitors")
            var casa: JSONObject? = null; var osp: JSONObject? = null
            for (q in 0 until squadre.length()) {
                val s = squadre.getJSONObject(q)
                if (s.optString("homeAway") == "home") casa = s else osp = s
            }
            if (casa == null || osp == null) return@mapNotNull null
            val st = e.getJSONObject("status").getJSONObject("type")
            val stato = when (st.optString("state")) {
                "in" -> StatoPartita.LIVE
                "post" -> StatoPartita.FINITA
                else -> StatoPartita.PRIMA
            }
            fun nomeSquadra(s: JSONObject) = s.getJSONObject("team").let { t ->
                t.optString("shortDisplayName").ifEmpty { t.optString("displayName") }
            }
            fun gol(s: JSONObject) = if (stato == StatoPartita.PRIMA) null else s.optString("score").toIntOrNull()
            Partita(
                id = e.getString("id"), lega = nome,
                casa = nomeSquadra(casa), ospite = nomeSquadra(osp),
                golCasa = gol(casa), golOspite = gol(osp),
                stato = stato, dettaglio = st.optString("shortDetail"),
                inizio = iso.parse(e.getString("date"))?.time ?: 0L,
                casaId = casa.getJSONObject("team").optString("id"),
                ospiteId = osp.getJSONObject("team").optString("id"),
            )
        }
    } catch (_: Exception) {
        null // rete assente o API cambiata: si riprova al prossimo giro
    }

    private val leghe = listOf("ita.1" to "SERIE A", "uefa.champions" to "CHAMPIONS")
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var attivo = false
    private var prossimo = 60_000L

    private val tick = object : Runnable {
        override fun run() {
            scarica()
            if (attivo) ui.postDelayed(this, prossimo)
        }
    }

    fun start() { if (!attivo) { attivo = true; ui.post(tick) } }
    fun stop() { attivo = false; ui.removeCallbacks(tick) }

    /** Partite già scaricate per (lega, giorno), con l'ora del download. */
    private val cache = HashMap<String, Pair<Long, List<Partita>>>()

    private fun scarica() {
        io.execute {
            val giorno = java.text.SimpleDateFormat("yyyyMMdd", Locale.US)
            val ora = System.currentTimeMillis()
            val oggiKey = giorno.format(java.util.Date(ora))
            val tutte = mutableListOf<Partita>()
            for ((codice, nome) in leghe) {
                for (offset in -1..5) {
                    val g = giorno.format(java.util.Date(ora + offset * 86_400_000L))
                    val chiave = "$codice/$g"
                    val salvata = cache[chiave]
                    // Oggi si aggiorna sempre; gli altri giorni ogni 30 minuti
                    val vecchia = salvata == null || g == oggiKey || ora - salvata.first > 30 * 60_000L
                    val lista = if (vecchia) scaricaGiorno(codice, nome, g)?.also { cache[chiave] = ora to it } ?: salvata?.second
                        else salvata.second
                    if (lista != null) tutte += lista
                }
            }
            val oggi = oggiKey
            // Prima le partite in corso, poi quelle di oggi e le prossime, infine i risultati recenti
            val ordinate = tutte.distinctBy { it.id }.sortedWith(compareBy<Partita>(
                { when {
                    it.stato == StatoPartita.LIVE -> 0
                    giorno.format(java.util.Date(it.inizio)) == oggi -> 1
                    it.stato == StatoPartita.PRIMA -> 2
                    else -> 3
                } },
                { if (it.stato == StatoPartita.FINITA) -it.inizio else it.inizio },
            )).take(18)
            // Aggiorna ogni 30 s se c'è una partita in corso o che sta per iniziare, altrimenti ogni 10 minuti
            val caldo = ordinate.any { it.stato == StatoPartita.LIVE || (it.stato == StatoPartita.PRIMA && it.inizio - ora < 15 * 60_000) }
            prossimo = if (caldo) 30_000L else 10 * 60_000L
            val serieA = tutte.filter { it.lega == "SERIE A" }.distinctBy { it.id }
            val classifica = classificaLive(serieA, ora)
            ui.post {
                if (!attivo) return@post
                onData(ordinate)
                if (classifica.isNotEmpty()) onClassifica(classifica)
            }
        }
    }

    // ---------- classifica ----------
    private class Riga(val id: String, val nome: String, val pos: Int, val punti: Int, val giocate: Int, val gf: Int, val gs: Int)
    private var ufficiale: List<Riga> = emptyList()
    private var ufficialeAt = 0L
    private var finiteViste = emptySet<String>()

    private fun scaricaClassifica(): List<Riga>? = try {
        val c = URL("https://site.api.espn.com/apis/v2/sports/soccer/ita.1/standings").openConnection() as HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 15_000
        val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        c.disconnect()
        val e = j.getJSONArray("children").getJSONObject(0).getJSONObject("standings").getJSONArray("entries")
        (0 until e.length()).map { k ->
            val x = e.getJSONObject(k)
            val t = x.getJSONObject("team")
            val st = HashMap<String, Int>()
            val arr = x.getJSONArray("stats")
            for (q in 0 until arr.length()) arr.getJSONObject(q).let { st[it.optString("name")] = it.optDouble("value", 0.0).toInt() }
            Riga(t.optString("id"), t.optString("shortDisplayName").ifEmpty { t.optString("displayName") },
                st["rank"] ?: (k + 1), st["points"] ?: 0, st["gamesPlayed"] ?: 0, st["pointsFor"] ?: 0, st["pointsAgainst"] ?: 0)
        }.sortedBy { it.pos }
    } catch (_: Exception) { null }

    /** Classifica ufficiale + i risultati parziali delle partite in corso. */
    private fun classificaLive(serieA: List<Partita>, ora: Long): List<Squadra> {
        // La classifica ufficiale si riscarica ogni 10 minuti e quando finisce una partita
        val finite = serieA.filter { it.stato == StatoPartita.FINITA }.map { it.id }.toSet()
        if (ufficiale.isEmpty() || ora - ufficialeAt > 10 * 60_000L || !finiteViste.containsAll(finite)) {
            scaricaClassifica()?.let { ufficiale = it; ufficialeAt = ora; finiteViste = finite }
        }
        if (ufficiale.isEmpty()) return emptyList()
        class Acc(val r: Riga) { var punti = r.punti; var giocate = r.giocate; var gf = r.gf; var gs = r.gs; var inCampo = false }
        val acc = ufficiale.associate { it.id to Acc(it) }
        for (p in serieA) {
            if (p.stato != StatoPartita.LIVE) continue
            val gc = p.golCasa ?: 0; val go = p.golOspite ?: 0
            fun applica(id: String, fatti: Int, subiti: Int) {
                val a = acc[id] ?: return
                a.giocate++; a.gf += fatti; a.gs += subiti; a.inCampo = true
                a.punti += when { fatti > subiti -> 3; fatti == subiti -> 1; else -> 0 }
            }
            applica(p.casaId, gc, go); applica(p.ospiteId, go, gc)
        }
        return acc.values.sortedWith(compareByDescending<Acc> { it.punti }.thenByDescending { it.gf - it.gs }
            .thenByDescending { it.gf }.thenBy { it.r.pos })
            .mapIndexed { i, a -> Squadra(a.r.id, a.r.nome, i + 1, a.r.pos, a.punti, a.giocate, a.gf - a.gs, a.inCampo) }
    }
}

// =====================================================================
// Notizie: "Ultim'ora" di ANSA via RSS
// =====================================================================

class Notizia(val titolo: String, val link: String, val ora: Long)

class NotizieClient(private val onData: (List<Notizia>) -> Unit) {
    companion object {
        const val FONTE = "ANSA"
        const val URL_RSS = "https://www.ansa.it/sito/notizie/topnews/topnews_rss.xml"
        const val INTERVALLO_MS = 10 * 60_000L
    }

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var attivo = false
    private var ok = false

    private val tick = object : Runnable {
        override fun run() {
            scarica()
            if (attivo) ui.postDelayed(this, if (ok) INTERVALLO_MS else 60_000L)
        }
    }

    fun start() { if (!attivo) { attivo = true; ui.post(tick) } }
    fun stop() { attivo = false; ui.removeCallbacks(tick) }

    private fun scarica() {
        io.execute {
            try {
                val c = URL(URL_RSS).openConnection() as HttpURLConnection
                c.connectTimeout = 8_000; c.readTimeout = 15_000
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android TV)")
                val data = java.text.SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US)
                val lista = mutableListOf<Notizia>()
                c.inputStream.use { input ->
                    val xp = android.util.Xml.newPullParser()
                    xp.setInput(input, null)
                    var dentroItem = false
                    var titolo = ""; var link = ""; var ora = 0L
                    var ev = xp.eventType
                    while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                        if (ev == org.xmlpull.v1.XmlPullParser.START_TAG) {
                            when (xp.name) {
                                "item" -> { dentroItem = true; titolo = ""; link = ""; ora = 0L }
                                "title" -> if (dentroItem) titolo = xp.nextText().trim()
                                "link" -> if (dentroItem) link = xp.nextText().trim()
                                "pubDate" -> if (dentroItem) ora = try { data.parse(xp.nextText().trim())?.time ?: 0L } catch (_: Exception) { 0L }
                            }
                        } else if (ev == org.xmlpull.v1.XmlPullParser.END_TAG && xp.name == "item") {
                            dentroItem = false
                            if (titolo.isNotEmpty()) lista += Notizia(titolo, link, ora)
                        }
                        ev = xp.next()
                    }
                }
                c.disconnect()
                ok = lista.isNotEmpty()
                if (ok) ui.post { if (attivo) onData(lista.sortedByDescending { it.ora }) }
            } catch (_: Exception) {
                ok = false
            }
        }
    }
}

// =====================================================================
// La Terra dallo spazio: le ultime foto dei satelliti geostazionari
// (CIRA/RAMMB SLIDER, Colorado State University: Meteosat, GOES, Himawari)
// =====================================================================

class Satellite(val id: String, val nome: String, val zona: String, val ogniMs: Long)

class ImmagineTerra(val sat: Satellite, val bitmap: android.graphics.Bitmap, val scattata: Long)

class TerraClient(private val onData: (ImmagineTerra) -> Unit) {
    companion object {
        const val BASE = "https://slider.cira.colostate.edu"
        val SATELLITI = listOf(
            Satellite("meteosat-0deg", "METEOSAT · 0°", "EUROPA · AFRICA", 15 * 60_000L),
            Satellite("goes-19", "GOES-19 · 75° O", "AMERICHE", 60 * 60_000L),
            Satellite("himawari", "HIMAWARI-9 · 141° E", "ASIA · OCEANIA", 60 * 60_000L),
        )
    }

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var attivo = false
    private val ultimoControllo = HashMap<String, Long>()
    private val ultimoScatto = HashMap<String, Long>()

    private val tick = object : Runnable {
        override fun run() {
            scarica()
            if (attivo) ui.postDelayed(this, 60_000)
        }
    }

    fun start() { if (!attivo) { attivo = true; ui.post(tick) } }
    fun stop() { attivo = false; ui.removeCallbacks(tick) }

    private fun apri(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000; readTimeout = 30_000; instanceFollowRedirects = true
        }

    private fun scarica() {
        io.execute {
            val utc = java.text.SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            for (sat in SATELLITI) {
                val ora = System.currentTimeMillis()
                if (ora - (ultimoControllo[sat.id] ?: 0L) < sat.ogniMs) continue
                try {
                    val c = apri("$BASE/data/json/${sat.id}/full_disk/geocolor/latest_times.json")
                    val ts = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                        .getJSONArray("timestamps_int").get(0).toString()
                    c.disconnect()
                    ultimoControllo[sat.id] = ora
                    val scattata = utc.parse(ts)?.time ?: continue
                    if (scattata == ultimoScatto[sat.id]) continue // nessuna foto nuova
                    val img = apri("$BASE/data/imagery/${ts.substring(0, 4)}/${ts.substring(4, 6)}/${ts.substring(6, 8)}/" +
                        "${sat.id}---full_disk/geocolor/$ts/00/000_000.png")
                    // Basta mezza risoluzione per il widget: meno memoria sul Chromecast
                    val opz = android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }
                    val bmp = img.inputStream.use { android.graphics.BitmapFactory.decodeStream(it, null, opz) }
                    img.disconnect()
                    if (bmp != null) {
                        ultimoScatto[sat.id] = scattata
                        ui.post { if (attivo) onData(ImmagineTerra(sat, bmp, scattata)) }
                    }
                } catch (_: Exception) {
                    // satellite non disponibile ora: riprova al prossimo giro
                }
            }
        }
    }
}
