package dev.orbita.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import java.util.Locale
import kotlin.math.sin

/**
 * Salvaschermo "Synthwave ambient": orologio grande sopra il sole retrò e una barra in basso
 * con meteo, l'ultima notizia e le partite (le partite in corso hanno la precedenza).
 */
class AmbientView(ctx: Context) : NeonView(ctx) {

    init {
        particelle = true
    }

    private var meteo: MeteoEsteso? = null
    private var notizie: List<Notizia> = emptyList()
    private var partite: List<Partita> = emptyList()

    fun setMeteo(m: MeteoEsteso) { meteo = m }
    fun setNotizie(l: List<Notizia>) { notizie = l }
    fun setPartite(l: List<Partita>) { partite = l }

    private val shOra = LinearGradient(0f, 120f, 0f, 250f, N.GOLD, N.MAGENTA, Shader.TileMode.CLAMP)
    private val fOraPartita = java.text.SimpleDateFormat("EEE HH:mm", Locale.ITALY)

    override fun onDraw(canvas: Canvas) {
        val t = iniziaFrame(canvas)
        val now = SystemClock.elapsedRealtime()

        // L'orologio "galleggia" lentamente: bello da vedere e protegge lo schermo dal burn-in
        val galleggia = sin(t * 0.15f) * 10f
        text(canvas, strOra, 640f, 238f + galleggia, 168f, N.TEXT, tfThin, align = Paint.Align.CENTER,
            shader = shOra, glow = N.MAGENTA)
        text(canvas, strData, 640f, 282f + galleggia, 16f, N.withAlpha(N.TEXT, 210), tfCond,
            align = Paint.Align.CENTER, spacing = 0.35f, glow = N.VIOLET)
        text(canvas, "◆  $nomeFase  ◆", 640f, 310f + galleggia, 11f, N.AMBER, tfCond, align = Paint.Align.CENTER, spacing = 0.4f)

        val r = RectF(40f, 590f, 1240f, 684f)
        pannello(canvas, r.left, r.top, r.right, r.bottom, null)
        disegnaMeteo(canvas, RectF(r.left, r.top, 330f, r.bottom), t)
        separatore(canvas, 340f, r)
        disegnaNotizia(canvas, RectF(350f, r.top, 880f, r.bottom), now)
        separatore(canvas, 890f, r)
        disegnaPartita(canvas, RectF(900f, r.top, r.right, r.bottom), t, now)

        fineFrame(canvas)
    }

    private fun separatore(c: Canvas, x: Float, r: RectF) {
        pStroke.reset(); pStroke.isAntiAlias = true; pStroke.strokeWidth = 1f; pStroke.color = N.withAlpha(N.VIOLET, 120)
        c.drawLine(x, r.top + 16f, x, r.bottom - 16f, pStroke)
    }

    private fun disegnaMeteo(c: Canvas, r: RectF, t: Float) {
        val m = meteo?.attuale ?: run {
            text(c, "METEO IN ARRIVO…", r.centerX(), r.centerY() + 5f, 12f, N.DIM, tfCond, align = Paint.Align.CENTER, spacing = 0.2f)
            return
        }
        iconaMeteo(c, m.codice, r.left + 62f, r.centerY() - 2f, 56f, t)
        text(c, "${m.temp}°", r.left + 106f, r.centerY() + 16f, 44f, N.TEXT, tfThin, glow = N.CYAN)
        text(c, descriviMeteo(m.codice), r.left + 186f, r.centerY() - 4f, 12f, N.CYAN, tfCond, spacing = 0.12f)
        text(c, "${m.luogo}  ${m.min}°/${m.max}°", r.left + 186f, r.centerY() + 14f, 10.5f, N.DIM, tfMono)
    }

    private fun disegnaNotizia(c: Canvas, r: RectF, now: Long) {
        if (notizie.isEmpty()) {
            text(c, "NOTIZIE IN ARRIVO…", r.centerX(), r.centerY() + 5f, 12f, N.DIM, tfCond, align = Paint.Align.CENTER, spacing = 0.2f)
            return
        }
        // Una notizia ogni 12 secondi, con dissolvenza
        val periodo = 12_000L
        val i = ((now / periodo) % notizie.size).toInt()
        val fase = (now % periodo).toFloat() / periodo
        val alpha = (255 * minOf(1f, fase * 8f, (1f - fase) * 8f)).toInt()
        text(c, "ULTIM'ORA · ${NotizieClient.FONTE}", r.left + 16f, r.top + 26f, 10f, N.MAGENTA, tfCond, spacing = 0.22f)
        aCapo(notizie[i].titolo, 15f, tfCond, r.width() - 32f, 2).forEachIndexed { k, s ->
            text(c, s, r.left + 16f, r.top + 50f + k * 20f, 15f, N.withAlpha(N.TEXT, alpha), tfCond)
        }
    }

    private fun disegnaPartita(c: Canvas, r: RectF, t: Float, now: Long) {
        if (partite.isEmpty()) {
            text(c, "NESSUNA PARTITA IN PROGRAMMA", r.centerX(), r.centerY() + 5f, 11f, N.DIM, tfCond, align = Paint.Align.CENTER, spacing = 0.18f)
            return
        }
        // Se ci sono partite in corso mostra solo quelle, a rotazione; altrimenti le prossime
        val live = partite.filter { it.stato == StatoPartita.LIVE }
        val lista = live.ifEmpty { partite.filter { it.stato == StatoPartita.PRIMA }.ifEmpty { partite } }.take(8)
        val p = lista[((now / 8_000) % lista.size).toInt()]
        val colLega = if (p.lega == "CHAMPIONS") N.CYAN else N.AMBER
        text(c, if (p.lega == "CHAMPIONS") "CHAMPIONS LEAGUE" else "SERIE A", r.left + 16f, r.top + 26f, 10f, colLega, tfCond, spacing = 0.22f)
        val stato = when (p.stato) {
            StatoPartita.LIVE -> p.dettaglio.ifEmpty { "LIVE" }
            StatoPartita.FINITA -> "FINALE"
            StatoPartita.PRIMA -> fOraPartita.format(java.util.Date(p.inizio)).uppercase(Locale.ITALY)
        }
        if (p.stato == StatoPartita.LIVE) {
            glowDot(c, r.right - 20f - misura(stato, 10f, tfMono) - 8f, r.top + 22.5f, 2.5f, N.DOWN, 0.5f + 0.5f * sin(t * 5f))
        }
        text(c, stato, r.right - 20f, r.top + 26f, 10f, if (p.stato == StatoPartita.LIVE) N.DOWN else N.DIM, tfMono, align = Paint.Align.RIGHT)
        val punteggio = if (p.golCasa != null && p.golOspite != null) "${p.golCasa} – ${p.golOspite}" else "VS"
        text(c, p.casa.uppercase(Locale.ITALY).take(13), r.left + 16f, r.top + 62f, 15f, N.TEXT, tfCond, spacing = 0.05f)
        text(c, punteggio, r.centerX() + 20f, r.top + 62f, 19f, if (p.stato == StatoPartita.LIVE) N.GOLD else N.TEXT, tfMono,
            align = Paint.Align.CENTER, glow = if (p.stato == StatoPartita.LIVE) N.MAGENTA else 0)
        text(c, p.ospite.uppercase(Locale.ITALY).take(13), r.right - 20f, r.top + 62f, 15f, N.TEXT, tfCond,
            align = Paint.Align.RIGHT, spacing = 0.05f)
    }
}
