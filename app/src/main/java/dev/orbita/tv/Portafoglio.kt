package dev.orbita.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

// =====================================================================
// Paper trading: la composizione del portafoglio la manda il Mac
// (sync_tv.sh, solo quando cambia); i prezzi la TV li scarica da sola.
// =====================================================================

/** Riceve dal Mac (via adb) il portafoglio aggiornato. Solo la shell adb può inviarlo (permesso DUMP). */
class PortafoglioReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val b64 = i.getStringExtra("stato64") ?: return
        val json = try { String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT)) } catch (_: Exception) { return }
        try { JSONObject(json) } catch (_: Exception) { return }
        c.getSharedPreferences("trading", Context.MODE_PRIVATE).edit().putString("stato", json).apply()
        PortafoglioClient.cambiato = true
    }
}

class Portafoglio(
    val valore: Double,
    val capitale: Double,
    val buyHold: Double,
    val oggi: Double,          // variazione di oggi in €
    val storico: List<Double>, // valore negli ultimi ~22 giorni di borsa, con le quote attuali
    val aggiornato: Long,
)

class PortafoglioClient(private val ctx: Context, private val onData: (Portafoglio?) -> Unit) {
    companion object { @Volatile var cambiato = false }

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var attivo = false

    private val tick = object : Runnable {
        override fun run() {
            scarica()
            if (attivo) ui.postDelayed(this, intervallo())
        }
    }
    private val controllo = object : Runnable {
        override fun run() {
            if (cambiato) { cambiato = false; scarica() }
            if (attivo) ui.postDelayed(this, 5_000)
        }
    }

    fun start() { if (!attivo) { attivo = true; ui.post(tick); ui.postDelayed(controllo, 5_000) } }
    fun stop() { attivo = false; ui.removeCallbacks(tick); ui.removeCallbacks(controllo) }

    /** Borsa aperta (lun-ven 9:00-17:40 ora italiana): ogni 5 minuti, altrimenti ogni ora. */
    private fun intervallo(): Long {
        val c = Calendar.getInstance(TimeZone.getTimeZone("Europe/Rome"))
        val g = c.get(Calendar.DAY_OF_WEEK)
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        return if (g in Calendar.MONDAY..Calendar.FRIDAY && m in 540..1060) 5 * 60_000L else 60 * 60_000L
    }

    private class Prezzi(val ultimo: Double, val ieri: Double, val chiusure: List<Double>)

    private fun prezzi(ticker: String): Prezzi? = try {
        val c = URL("https://query1.finance.yahoo.com/v8/finance/chart/$ticker?range=1mo&interval=1d").openConnection() as HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android TV)")
        val r = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONObject("chart").getJSONArray("result").getJSONObject(0)
        c.disconnect()
        // Il "prezzo attuale" di Yahoo a volte è fermo a giorni prima: uso l'ultima candela giornaliera,
        // che durante la seduta è quella di oggi (in corso), come fa paper.py sul Mac.
        val cl = r.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close")
        val chiusure = (0 until cl.length()).filter { !cl.isNull(it) }.map { cl.getDouble(it) }
        if (chiusure.size < 2) null
        else Prezzi(chiusure.last(), chiusure[chiusure.size - 2], chiusure)
    } catch (_: Exception) { null }

    private fun scarica() {
        val stato = ctx.getSharedPreferences("trading", Context.MODE_PRIVATE).getString("stato", null)
        // Nessun portafoglio (o "{}" inviato per nasconderlo): il widget sparisce
        if (stato == null || JSONObject(stato).optJSONObject("conti")?.length() ?: 0 == 0) { onData(null); return }
        io.execute {
            try {
                val s = JSONObject(stato)
                val conti = s.getJSONObject("conti")
                var valore = 0.0; var bh = 0.0; var oggi = 0.0
                var storico: DoubleArray? = null
                for (t in conti.keys()) {
                    val a = conti.getJSONObject(t)
                    val p = prezzi(t) ?: return@execute
                    val azioni = a.optDouble("azioni", 0.0)
                    val liq = a.optDouble("liquidita", 0.0)
                    valore += azioni * p.ultimo + liq
                    bh += a.optDouble("quota_iniziale") * p.ultimo / a.optDouble("prezzo_iniziale", p.ultimo)
                    oggi += azioni * (p.ultimo - p.ieri)
                    val serie = p.chiusure.map { azioni * it + liq }
                    storico = storico?.let { prec ->
                        val n = minOf(prec.size, serie.size)
                        DoubleArray(n) { prec[prec.size - n + it] + serie[serie.size - n + it] }
                    } ?: serie.toDoubleArray()
                }
                val pf = Portafoglio(valore, s.optDouble("capitale_iniziale", valore), bh, oggi,
                    storico?.toList() ?: emptyList(), System.currentTimeMillis())
                ui.post { if (attivo) onData(pf) }
            } catch (_: Exception) {
                // prezzi non disponibili: riprova al prossimo giro
            }
        }
    }
}
