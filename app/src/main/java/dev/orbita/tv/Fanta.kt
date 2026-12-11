package dev.orbita.tv

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

// =====================================================================
// Fantacalcio: la tua rosa con le probabili formazioni (Gazzetta) e i
// bonus/malus in tempo reale calcolati dalle statistiche ESPN.
// I voti non ci sono: escono solo a fine giornata e non sono pubblici.
// =====================================================================

enum class StatoFanta { TITOLARE, BALLOTTAGGIO, PANCHINA, INDISPONIBILE, SQUALIFICATO, SCONOSCIUTO }

class Giocatore(
    val nome: String,          // come l'hai scritto tu
    val squadra: String,       // squadra trovata nelle probabili ("" se non trovata)
    val stato: StatoFanta,
    val nota: String,          // "55%", "rientro alla 17"...
    val ufficiale: Boolean,    // formazione ufficiale uscita (ESPN), non più probabile
    val partita: String,       // "UDI-FRO"
    val inizio: Long,
    val live: Boolean,
    val finita: Boolean,
    val inCampo: Boolean,      // ha giocato o sta giocando
    val bonus: Double,
    val eventi: String,        // "⚽⚽ 🅰 🟨"
    val gol: Int,
)

class FantaClient(private val rosa: () -> List<String>, private val onData: (List<Giocatore>) -> Unit) {

    companion object {
        fun norm(s: String): String = Normalizer.normalize(s.lowercase(Locale.ITALY)
            .replace("ø", "o").replace("æ", "ae").replace("ß", "ss").replace("đ", "d").replace("ł", "l").replace("ı", "i"),
            Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").lowercase(Locale.ITALY).replace(Regex("[^a-z ]"), " ").trim().replace(Regex(" +"), " ")

        /** "Lautaro" va bene per "Lautaro Martínez"; "Martinez" per "Lautaro Martinez". */
        fun stessoNome(mio: String, altro: String): Boolean {
            val a = norm(mio); val b = norm(altro)
            if (a.isEmpty() || b.isEmpty()) return false
            if (a == b) return true
            val ta = a.split(" "); val tb = b.split(" ")
            return ta.all { it in tb } || tb.all { it in ta }
        }

        fun stessaSquadra(a: String, b: String): Boolean {
            val x = norm(a).replace("as ", "").replace("ac ", "").replace("hellas ", "").replace(" milan", "").trim()
            val y = norm(b).replace("as ", "").replace("ac ", "").replace("hellas ", "").replace(" milan", "").trim()
            return x.isNotEmpty() && (x == y || x.contains(y) || y.contains(x))
        }

        fun sigla(s: String) = norm(s).replace("as ", "").replace("ac ", "").take(3).uppercase(Locale.ITALY)
    }

    // ---------- probabili formazioni ----------
    private class Probabile(val nome: String, val stato: StatoFanta, val nota: String)
    private class Gara(val casa: String, val ospite: String, val inizio: Long, val giocatori: Map<String, List<Probabile>>)

    private fun scaricaPagina(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android TV)")
        return c.inputStream.bufferedReader().use { it.readText() }.also { c.disconnect() }
    }

    private fun pulisci(s: String) = s.replace("&#x27;", "'").replace("&amp;", "&").replace("&quot;", "\"").trim()

    private fun scaricaProbabili(): List<Gara>? = try {
        val html = scaricaPagina("https://www.gazzetta.it/Calcio/prob_form/")
        val anno = Calendar.getInstance().get(Calendar.YEAR)
        val mese = Calendar.getInstance().get(Calendar.MONTH) + 1
        html.split("class=\"bck-box-match-details\"").drop(1).mapNotNull { blocco ->
            val squadre = Regex("class=\"details-team__name\"[^>]*>([^<]+)<").findAll(blocco).map { pulisci(it.groupValues[1]) }.toList()
            if (squadre.size < 2) return@mapNotNull null
            // "Venerdì 11/12" e "Ore: 20:45"
            val d = Regex("(\\d{1,2})/(\\d{1,2})</strong>").find(blocco)
            val o = Regex("Ore:\\s*(\\d{1,2}):(\\d{2})").find(blocco)
            val inizio = if (d != null) Calendar.getInstance().apply {
                val m = d.groupValues[2].toInt()
                set(if (m < mese - 6) anno + 1 else if (m > mese + 6) anno - 1 else anno, m - 1, d.groupValues[1].toInt(),
                    o?.groupValues?.get(1)?.toInt() ?: 15, o?.groupValues?.get(2)?.toInt() ?: 0, 0)
            }.timeInMillis else 0L

            // Titolari: le due liste, prima casa poi ospite
            val liste = blocco.split("lineup-team__lineup-list").drop(1).take(2).map { l ->
                Regex("lineup-team__name\">([^<]+)<").findAll(l.substringBefore("</ul>")).map { pulisci(it.groupValues[1]) }.toList()
            }
            // Note: ogni etichetta compare due volte, prima per la casa poi per l'ospite
            val pezzi = Regex("<[^>]+>").split(blocco.substringAfter("match-details__notes")).map { pulisci(it) }.filter { it.isNotEmpty() }
            val note = HashMap<String, MutableList<String>>()
            pezzi.forEachIndexed { i, p ->
                if (p.endsWith(":") && i + 1 < pezzi.size) note.getOrPut(p.dropLast(1).lowercase(Locale.ITALY)) { mutableListOf() } += pezzi[i + 1]
            }
            fun voci(etichetta: String, lato: Int): List<String> {
                val v = note[etichetta]?.getOrNull(lato) ?: return emptyList()
                if (v.equals("Nessuno", true)) return emptyList()
                return v.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            }
            val giocatori = HashMap<String, List<Probabile>>()
            for (lato in 0..1) {
                val out = mutableListOf<Probabile>()
                // ballottaggi: "Cittadini-Calvani 55-45 %"
                val ball = HashMap<String, String>()
                for (b in voci("ballottaggio", lato)) {
                    val m = Regex("^(.+?)\\s+(\\d+)-(\\d+)\\s*%").find(b) ?: continue
                    val nomi = m.groupValues[1].split("-")
                    if (nomi.size == 2) { ball[norm(nomi[0])] = m.groupValues[2] + "%"; ball[norm(nomi[1])] = m.groupValues[3] + "%" }
                }
                liste.getOrNull(lato)?.forEach { n ->
                    val pct = ball[norm(n)]
                    out += Probabile(n, if (pct != null) StatoFanta.BALLOTTAGGIO else StatoFanta.TITOLARE, pct ?: "")
                }
                ball.forEach { (n, pct) -> if (out.none { norm(it.nome) == n }) out += Probabile(n, StatoFanta.BALLOTTAGGIO, pct) }
                voci("panchina", lato).forEach { out += Probabile(it.replace(Regex("^\\d+\\s+"), ""), StatoFanta.PANCHINA, "") }
                voci("squalificati", lato).forEach { out += Probabile(it.substringBefore("(").trim(), StatoFanta.SQUALIFICATO, "") }
                voci("indisponibili", lato).forEach {
                    out += Probabile(it.substringBefore("(").trim(), StatoFanta.INDISPONIBILE,
                        it.substringAfter("(", "").substringBefore(")").lowercase(Locale.ITALY))
                }
                giocatori[squadre[lato]] = out
            }
            Gara(squadre[0], squadre[1], inizio, giocatori)
        }
    } catch (_: Exception) { null }

    // ---------- live da ESPN ----------
    private class Live(val nome: String, val squadra: String, val portiere: Boolean, val titolare: Boolean, val entrato: Boolean,
                       val gol: Int, val assist: Int, val gialli: Int, val rossi: Int, val autogol: Int, val subiti: Int)
    private class PartitaEspn(val id: String, val casa: String, val ospite: String, val stato: StatoPartita, val inizio: Long)

    private fun json(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 15_000
        return JSONObject(c.inputStream.bufferedReader().use { it.readText() }).also { c.disconnect() }
    }

    private fun partiteDelGiorno(giorno: String): List<PartitaEspn> = try {
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mmX", Locale.US)
        val ev = json("https://site.api.espn.com/apis/site/v2/sports/soccer/ita.1/scoreboard?dates=$giorno").optJSONArray("events") ?: JSONArray()
        (0 until ev.length()).map { k ->
            val e = ev.getJSONObject(k)
            val comp = e.getJSONArray("competitions").getJSONObject(0).getJSONArray("competitors")
            var casa = ""; var osp = ""
            for (q in 0 until comp.length()) comp.getJSONObject(q).let { s ->
                val n = s.getJSONObject("team").optString("shortDisplayName")
                if (s.optString("homeAway") == "home") casa = n else osp = n
            }
            val st = when (e.getJSONObject("status").getJSONObject("type").optString("state")) {
                "in" -> StatoPartita.LIVE; "post" -> StatoPartita.FINITA; else -> StatoPartita.PRIMA
            }
            PartitaEspn(e.getString("id"), casa, osp, st, iso.parse(e.getString("date"))?.time ?: 0L)
        }
    } catch (_: Exception) { emptyList() }

    private fun tabellino(id: String): List<Live>? = try {
        val r = json("https://site.api.espn.com/apis/site/v2/sports/soccer/ita.1/summary?event=$id").optJSONArray("rosters") ?: JSONArray()
        val out = mutableListOf<Live>()
        for (t in 0 until r.length()) {
            val team = r.getJSONObject(t)
            val sq = team.getJSONObject("team").optString("shortDisplayName").ifEmpty { team.getJSONObject("team").optString("displayName") }
            val ros = team.optJSONArray("roster") ?: continue
            for (k in 0 until ros.length()) {
                val p = ros.getJSONObject(k)
                val st = HashMap<String, Int>()
                p.optJSONArray("stats")?.let { a -> for (q in 0 until a.length()) a.getJSONObject(q).let { st[it.optString("name")] = it.optDouble("value", 0.0).toInt() } }
                out += Live(p.getJSONObject("athlete").optString("displayName"), sq,
                    p.optJSONObject("position")?.optString("abbreviation") == "G",
                    p.optBoolean("starter"), p.optBoolean("subbedIn"),
                    st["totalGoals"] ?: 0, st["goalAssists"] ?: 0, st["yellowCards"] ?: 0, st["redCards"] ?: 0,
                    st["ownGoals"] ?: 0, st["goalsConceded"] ?: 0)
            }
        }
        out
    } catch (_: Exception) { null }

    // ---------- ciclo ----------
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var attivo = false
    private var prossimo = 60_000L
    private var gare: List<Gara> = emptyList()
    private var gareAt = 0L
    private val tabellini = HashMap<String, Pair<Long, List<Live>>>()
    private val giorni = HashMap<String, Pair<Long, List<PartitaEspn>>>()

    private val tick = object : Runnable {
        override fun run() {
            scarica()
            if (attivo) ui.postDelayed(this, prossimo)
        }
    }

    fun start() { if (!attivo) { attivo = true; ui.post(tick) } }
    fun stop() { attivo = false; ui.removeCallbacks(tick) }
    fun aggiornaOra() { if (attivo) { ui.removeCallbacks(tick); gareAt = 0L; ui.post(tick) } }

    private fun scarica() {
        val miei = rosa()
        if (miei.isEmpty()) { ui.post { if (attivo) onData(emptyList()) }; return }
        io.execute {
            val ora = System.currentTimeMillis()
            // Le probabili cambiano poche volte al giorno: ogni ora basta
            if (gare.isEmpty() || ora - gareAt > 60 * 60_000L) scaricaProbabili()?.let { if (it.isNotEmpty()) { gare = it; gareAt = ora } }

            // Le partite ESPN dei giorni della giornata (dal primo match fino a oggi)
            val fmt = java.text.SimpleDateFormat("yyyyMMdd", Locale.US)
            val giorniGiornata = gare.map { fmt.format(java.util.Date(it.inizio)) }.toSortedSet()
            val espn = mutableListOf<PartitaEspn>()
            for (g in giorniGiornata) {
                if (g > fmt.format(java.util.Date(ora))) continue
                val c = giorni[g]
                val vecchio = c == null || ora - c.first > (if (c.second.any { it.stato != StatoPartita.FINITA }) 60_000L else 6 * 3600_000L)
                val lista = if (vecchio) partiteDelGiorno(g).also { if (it.isNotEmpty()) giorni[g] = ora to it } else c!!.second
                espn += lista.ifEmpty { c?.second ?: emptyList() }
            }

            var caldo = false
            val risultato = miei.map { voce ->
                val nome = voce.substringBefore("/").trim()
                val squadraScelta = voce.substringAfter("/", "").trim()
                // 1) probabili: in quale squadra e con quale stato compare?
                var trovato: Probabile? = null; var squadra = ""; var gara: Gara? = null
                loop@ for (g in gare) for ((sq, lista) in g.giocatori) {
                    if (squadraScelta.isNotEmpty() && !stessaSquadra(sq, squadraScelta)) continue
                    val p = lista.firstOrNull { stessoNome(nome, it.nome) } ?: continue
                    trovato = p; squadra = sq; gara = g; break@loop
                }
                if (squadra.isEmpty() && squadraScelta.isNotEmpty()) {
                    squadra = squadraScelta
                    gara = gare.firstOrNull { stessaSquadra(it.casa, squadra) || stessaSquadra(it.ospite, squadra) }
                }
                // 2) ESPN: la sua partita e, se è iniziata o sta per iniziare, il tabellino
                val pe = if (squadra.isEmpty()) null else espn.firstOrNull { stessaSquadra(it.casa, squadra) || stessaSquadra(it.ospite, squadra) }
                var live: Live? = null
                var formazioneUscita = false
                if (pe != null && (pe.stato != StatoPartita.PRIMA || pe.inizio - ora < 75 * 60_000L)) {
                    val c = tabellini[pe.id]
                    val scade = when (pe.stato) { StatoPartita.FINITA -> 6 * 3600_000L; else -> 55_000L }
                    val tab = if (c == null || ora - c.first > scade) tabellino(pe.id)?.also { tabellini[pe.id] = ora to it } ?: c?.second else c.second
                    if (tab != null) {
                        formazioneUscita = tab.any { it.titolare }
                        live = tab.firstOrNull { stessaSquadra(it.squadra, squadra) && stessoNome(nome, it.nome) }
                    }
                }
                if (pe != null && (pe.stato == StatoPartita.LIVE || (pe.stato == StatoPartita.PRIMA && pe.inizio - ora < 75 * 60_000L))) caldo = true

                // 3) bonus/malus classici
                var bonus = 0.0
                val ev = StringBuilder()
                if (live != null) {
                    bonus += 3.0 * live.gol + 1.0 * live.assist - 0.5 * live.gialli - 1.0 * live.rossi - 2.0 * live.autogol
                    if (live.portiere && (live.titolare || live.entrato)) bonus -= live.subiti
                    repeat(live.gol) { ev.append("⚽") }
                    repeat(live.assist) { ev.append("Ⓐ") }
                    if (live.gialli > 0 && live.rossi == 0) ev.append("▮")
                    if (live.rossi > 0) ev.append("■")
                    repeat(live.autogol) { ev.append("⊘") }
                }
                val stato: StatoFanta
                val nota: String
                if (formazioneUscita && live != null) {
                    stato = if (live.titolare) StatoFanta.TITOLARE else StatoFanta.PANCHINA; nota = ""
                } else if (formazioneUscita && pe != null && squadra.isNotEmpty()) {
                    stato = StatoFanta.PANCHINA; nota = "NON CONVOCATO?"
                } else {
                    stato = trovato?.stato ?: StatoFanta.SCONOSCIUTO; nota = trovato?.nota ?: ""
                }
                val g0 = gara
                Giocatore(
                    nome = nome, squadra = squadra, stato = stato, nota = nota, ufficiale = formazioneUscita,
                    partita = if (g0 != null) "${sigla(g0.casa)}-${sigla(g0.ospite)}" else "",
                    inizio = pe?.inizio ?: g0?.inizio ?: 0L,
                    live = pe?.stato == StatoPartita.LIVE, finita = pe?.stato == StatoPartita.FINITA,
                    inCampo = live != null && (live.titolare || live.entrato),
                    bonus = bonus, eventi = ev.toString(), gol = live?.gol ?: 0,
                )
            }
            prossimo = if (caldo) 60_000L else 15 * 60_000L
            ui.post { if (attivo) onData(risultato) }
        }
    }
}
