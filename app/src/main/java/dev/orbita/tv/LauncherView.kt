package dev.orbita.tv

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Una tessera della home: un'app, una scorciatoia di sistema o un widget. */
class Voce(
    val etichetta: String,
    val intent: Intent?,
    val colore: Int,
    val banner: Bitmap? = null,
    val haBanner: Boolean = true,
    val icona: Int = 0,
) {
    val paint: Paint? = banner?.let {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
    }
    var focus = 0f
}

/**
 * La home di ORBITA: widget in alto, le app al centro, le scorciatoie di sistema in basso.
 * Si naviga con le frecce del telecomando; una cornice al neon rotante segue la selezione
 * e tutto lo sfondo prende il colore dell'app selezionata.
 */
class LauncherView(ctx: Context, private val apri: (Intent) -> Unit) : NeonView(ctx) {

    companion object {
        const val ICONA_TERMINALE = 1
        const val ICONA_IMPOSTAZIONI = 2
        const val ICONA_WIFI = 3
        const val ICONA_GRIGLIA = 4

        private const val TW = 208f; private const val TH = 117f; private const val GAP = 24f
        private const val APP_TOP = 356f
        private const val PILL_X0 = 600f; private const val PILL_W = 124f; private const val PILL_GAP = 10f
        private const val PILL_TOP = 46f; private const val PILL_H = 40f
        private val CALCIO = RectF(40f, 494f, 1240f, 626f)
        private const val CARTE = 6; private const val CARTA_W = 186f; private const val CARTA_GAP = 10f
    }

    init {
        aurora = true
        particelle = true
        isFocusable = true
    }

    // ---------- contenuti ----------
    private val widget = listOf(
        Voce("METEO", null, N.AMBER),
        Voce("NOTIZIE", null, N.MAGENTA),
        Voce("TERRA LIVE", Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://slider.cira.colostate.edu/")), N.CYAN),
    )
    private val rettWidget = listOf(RectF(40f, 140f, 440f, 304f), RectF(460f, 140f, 860f, 304f), RectF(880f, 140f, 1240f, 304f))
    private var app: List<Voce> = emptyList()
    private var sistema: List<Voce> = emptyList()

    private var meteo: MeteoEsteso? = null
    private var notizie: List<Notizia> = emptyList()
    private var indiceNotizia = 0
    private var cambioNotiziaAt = 0L
    /** Ultima foto di ogni satellite, con il suo pennello già pronto per disegnarla nel cerchio. */
    private class Foto(val img: ImmagineTerra, val paint: Paint)
    private val foto = LinkedHashMap<String, Foto>()
    private var indiceFoto = 0
    private var cambioFotoAt = 0L
    private var fotoPrima: Foto? = null

    private var utenteMosso = false
    private var partite: List<Partita> = emptyList()
    private val golVisti = HashMap<String, Int>()
    private val golAt = HashMap<String, Long>()
    private var avvisoGol: String? = null
    private var avvisoGolAt = -100_000L
    private var paginaCalcio = 0
    private var classifica: List<Squadra> = emptyList()
    private var fanta: List<Giocatore> = emptyList()
    private val golFanta = HashMap<String, Int>()
    private var scrollCalcio = 0f
    private var ultimoCambioPagina = 0L

    fun setApp(lista: List<Voce>) {
        app = lista
        // Al primo caricamento parti dalle app, a meno che l'utente non si sia già spostato
        if (!utenteMosso && lista.isNotEmpty()) riga = 2
        correggiFocus()
    }
    fun setSistema(lista: List<Voce>) { sistema = lista; correggiFocus() }
    fun setMeteo(m: MeteoEsteso) { meteo = m }
    fun setTerra(i: ImmagineTerra) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(i.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        foto[i.sat.id] = Foto(i, p)
    }
    fun setNotizie(lista: List<Notizia>) {
        val attuale = notizie.getOrNull(indiceNotizia)?.link
        notizie = lista
        // resta sulla notizia che stavi leggendo, se c'è ancora
        indiceNotizia = lista.indexOfFirst { it.link == attuale }.takeIf { it >= 0 } ?: 0
    }
    fun setClassifica(lista: List<Squadra>) { classifica = lista }
    private var portafoglio: Portafoglio? = null
    fun setPortafoglio(p: Portafoglio?) { portafoglio = p }
    fun setFanta(lista: List<Giocatore>) {
        val now = SystemClock.elapsedRealtime()
        for (g in lista) {
            val prima = golFanta[g.nome]
            if (prima != null && g.gol > prima && g.live) {
                avvisoGol = "⚽  FANTA!  +3  ${g.nome.uppercase(Locale.ITALY)}  ·  ${g.partita}"
                avvisoGolAt = now
            }
            golFanta[g.nome] = g.gol
        }
        fanta = lista
    }
    fun setCalcioIntent(i: Intent?) { calcio[0] = Voce("CALCIO LIVE", i, N.UP) }

    fun setPartite(lista: List<Partita>) {
        val now = SystemClock.elapsedRealtime()
        for (p in lista) {
            val tot = (p.golCasa ?: 0) + (p.golOspite ?: 0)
            val prima = golVisti[p.id]
            // Un gol nuovo rispetto all'aggiornamento precedente: accendi la scheda e mostra l'avviso
            if (prima != null && tot > prima && p.stato == StatoPartita.LIVE) {
                golAt[p.id] = now
                avvisoGol = "⚽  GOL!  ${p.casa} ${p.golCasa}–${p.golOspite} ${p.ospite}"
                avvisoGolAt = now
            }
            golVisti[p.id] = tot
        }
        partite = lista
        paginaCalcio = paginaCalcio.coerceIn(0, pagineCalcio() - 1)
    }

    // ---------- navigazione: 0 pulsanti in alto · 1 widget · 2 app · 3 calcio ----------
    private var riga = 2
    private val colonna = intArrayOf(0, 1, 0, 0)
    private val calcio = mutableListOf(Voce("CALCIO LIVE", null, N.UP))
    private fun righe() = listOf(sistema, widget, app, calcio)
    private fun voceCorrente(): Voce? = righe()[riga].getOrNull(colonna[riga])

    private var scroll = 0f
    private var scrollTarget = 0f
    private val cornice = RectF(560f, 350f, 760f, 480f)
    private var attivaAt = -10_000L

    private fun correggiFocus() {
        for (r in 0..3) colonna[r] = colonna[r].coerceIn(0, (righe()[r].size - 1).coerceAtLeast(0))
        if (righe()[riga].isEmpty()) riga = (0..3).firstOrNull { righe()[it].isNotEmpty() } ?: 1
        voceCorrente()?.let { tintaTarget = it.colore }
    }

    /** Premendo Home mentre sei già nella home: torna alla prima app. */
    fun home() {
        riga = if (app.isNotEmpty()) 2 else 1
        colonna[2] = 0
        correggiFocus()
    }

    fun tasto(code: Int): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> sposta(0, -1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> sposta(0, 1)
            KeyEvent.KEYCODE_DPAD_UP -> sposta(-1, 0)
            KeyEvent.KEYCODE_DPAD_DOWN -> sposta(1, 0)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                attivaAt = SystemClock.elapsedRealtime()
                val notizia = notizie.getOrNull(indiceNotizia)
                if (riga == 1 && colonna[1] == 1 && notizia != null) {
                    apri(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(notizia.link)))
                } else voceCorrente()?.intent?.let(apri)
            }
            else -> return false
        }
        return true
    }

    private fun sposta(dr: Int, dc: Int) {
        utenteMosso = true
        if (dr != 0) {
            var r = riga + dr
            while (r in 0..3 && righe()[r].isEmpty()) r += dr
            if (r !in 0..3) return
            // passando di riga, scegli la tessera più vicina in orizzontale
            val x = cornice.centerX()
            riga = r
            val lista = righe()[r]
            colonna[r] = lista.indices.minByOrNull { kotlin.math.abs(rettVoce(r, it).centerX() - x) } ?: 0
        } else if (riga == 3) {
            // Sul pannello del calcio, destra/sinistra sfogliano le partite
            paginaCalcio = (paginaCalcio + dc).coerceIn(0, pagineCalcio() - 1)
            ultimoCambioPagina = SystemClock.elapsedRealtime()
        } else {
            colonna[riga] = (colonna[riga] + dc).coerceIn(0, righe()[riga].size - 1)
        }
        voceCorrente()?.let { tintaTarget = it.colore }
    }

    private fun rettVoce(r: Int, i: Int, sc: Float = scroll): RectF = when (r) {
        0 -> { val x = PILL_X0 + i * (PILL_W + PILL_GAP); RectF(x, PILL_TOP, x + PILL_W, PILL_TOP + PILL_H) }
        1 -> rettWidget[i]
        2 -> { val x = 40f + i * (TW + GAP) - sc; RectF(x, APP_TOP, x + TW, APP_TOP + TH) }
        else -> RectF(CALCIO)
    }

    private fun paginePartite() = ((partite.size + CARTE - 1) / CARTE).coerceAtLeast(1)
    private fun pagineClassifica() = if (classifica.isNotEmpty()) 1 else 0
    private fun pagineFanta() = (fanta.size + 19) / 20
    private fun pagineCalcio() = paginePartite() + pagineClassifica() + pagineFanta()
    private fun suClassifica() = classifica.isNotEmpty() && paginaCalcio == paginePartite()
    private fun suFanta() = fanta.isNotEmpty() && paginaCalcio >= paginePartite() + pagineClassifica()

    // ---------- risorse grafiche ----------
    private val matrice = Matrix()
    private val clip = Path()
    private val pCornice = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        shader = SweepGradient(0f, 0f, intArrayOf(N.CYAN, N.MAGENTA, N.VIOLET, N.AMBER, N.CYAN), null)
    }
    private val pLuce = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, 90f, 0f,
            intArrayOf(0x00FFFFFF, 0x55FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
    }
        private val fIso = SimpleDateFormat("yyyy-MM-dd", Locale.ITALY)
    private val fGiorno = SimpleDateFormat("EEE", Locale.ITALY)
    private val fOraPartita = SimpleDateFormat("HH:mm", Locale.ITALY)
    private val fGiornoPartita = SimpleDateFormat("EEE HH:mm", Locale.ITALY)
    private val fChiaveGiorno = SimpleDateFormat("yyyyMMdd", Locale.ITALY)

    // =====================================================================

    override fun onDraw(canvas: Canvas) {
        val t = iniziaFrame(canvas)
        val now = SystemClock.elapsedRealtime()

        // Il meteo ha il suo widget: nell'intestazione lasciamo spazio ai pulsanti
        disegnaIntestazione(canvas, t, "SYNTHWAVE OS  //  $nomeFase", null)
        portafoglio?.let { disegnaPortafoglio(canvas, it, t) }

        if (riga == 2 && app.isNotEmpty()) {
            val xi = 40f + colonna[2] * (TW + GAP)
            if (xi - scrollTarget < 40f) scrollTarget = xi - 40f
            if (xi + TW - scrollTarget > 1240f) scrollTarget = xi + TW - 1240f
            val maxScroll = (40f + app.size * (TW + GAP) - GAP - 1240f).coerceAtLeast(0f)
            scrollTarget = scrollTarget.coerceIn(0f, maxScroll)
        }
        scroll = N.lerp(scroll, scrollTarget, 0.2f)

        righe().forEachIndexed { r, lista ->
            lista.forEachIndexed { i, v -> v.focus = N.lerp(v.focus, if (r == riga && i == colonna[riga]) 1f else 0f, 0.2f) }
        }

        // Pulsanti di sistema nell'intestazione
        sistema.forEachIndexed { i, v -> disegnaPulsante(canvas, rettVoce(0, i), v, t) }

        // Widget
        disegnaMeteo(canvas, rettWidget[0], t)
        disegnaNotizie(canvas, rettWidget[1], t, now)
        disegnaTerra(canvas, rettWidget[2], t, now)

        // App
        titoloRiga(canvas, "LE TUE APP", 342f, "${app.size}")
        if (riga == 2) voceCorrente()?.let {
            text(canvas, "▸ " + it.etichetta.uppercase(Locale.ITALY), 1240f, 342f, 14f, it.colore, tfCond,
                align = Paint.Align.RIGHT, spacing = 0.15f, glow = it.colore)
        }
        app.forEachIndexed { i, v ->
            val r = rettVoce(2, i)
            if (r.right > -20f && r.left < N.W + 20f) disegnaApp(canvas, r, v, t)
        }
        if (app.isEmpty()) text(canvas, "CARICAMENTO APP…", 640f, 420f, 14f, N.DIM, tfCond, align = Paint.Align.CENTER, spacing = 0.3f)

        // Calcio
        disegnaCalcio(canvas, t, now)

        // Cornice al neon che insegue la selezione
        voceCorrente()?.let { _ ->
            val target = RectF(rettVoce(riga, colonna[riga]))
            val gonfia = if (riga == 2) 0.1f * target.width() / 2 + 6f else 6f
            target.inset(-gonfia, -gonfia * target.height() / target.width() - (if (riga == 2) 4f else 0f))
            cornice.left = N.lerp(cornice.left, target.left, 0.25f)
            cornice.top = N.lerp(cornice.top, target.top, 0.25f)
            cornice.right = N.lerp(cornice.right, target.right, 0.25f)
            cornice.bottom = N.lerp(cornice.bottom, target.bottom, 0.25f)
            disegnaCornice(canvas, t, now)
        }

        disegnaPiede(canvas, t, now)
        fineFrame(canvas)
    }

    // ---------- pulsante nell'intestazione ----------
    private fun disegnaPulsante(c: Canvas, base: RectF, v: Voce, t: Float) {
        val f = v.focus
        val r = RectF(base).apply { inset(-4f * f, -3f * f) }
        pFill.reset(); pFill.isAntiAlias = true
        if (f > 0.02f) {
            pFill.color = N.withAlpha(v.colore, (50 * f).toInt())
            c.drawRoundRect(r.left - 8f, r.top - 6f, r.right + 8f, r.bottom + 8f, 26f, 26f, pFill)
        }
        pFill.color = N.PANEL
        c.drawRoundRect(r, 20f, 20f, pFill)
        pFill.color = N.withAlpha(v.colore, (25 + 45 * f).toInt())
        c.drawRoundRect(r, 20f, 20f, pFill)
        pBordo.alpha = (80 + 140 * f).toInt()
        c.drawRoundRect(r, 20f, 20f, pBordo)
        icona(c, v.icona, r.left + 20f, r.centerY(), 18f, v.colore, t, f)
        text(c, v.etichetta, r.left + 36f, r.centerY() + 4f, 10.5f, N.withAlpha(N.TEXT, (170 + 85 * f).toInt()), tfCond,
            spacing = 0.12f, glow = if (f > 0.5f) v.colore else 0)
    }

    // ---------- pannello calcio ----------
    private fun disegnaCalcio(c: Canvas, t: Float, now: Long) {
        val r = CALCIO
        pannello(c, r.left, r.top, r.right, r.bottom,
            when {
                suClassifica() -> "CLASSIFICA SERIE A  ·  LIVE"
                suFanta() -> "FANTACALCIO  ·  LA MIA SQUADRA" + fanta.filter { it.inCampo }.sumOf { it.bonus }.let { b ->
                    if (fanta.any { it.live || it.finita }) "  ·  BONUS ${if (b > 0) "+" else ""}${fmtBonus(b)}" else "  ·  PROBABILI FORMAZIONI" }
                else -> "CALCIO LIVE  ·  SERIE A  ·  CHAMPIONS LEAGUE"
            })
        val live = partite.count { it.stato == StatoPartita.LIVE }
        if (live > 0) {
            glowDot(c, r.right - 104f, r.top + 25f, 3.5f, N.DOWN, 0.5f + 0.5f * sin(t * 5f))
            text(c, "$live IN DIRETTA", r.right - 24f, r.top + 29f, 11f, N.DOWN, tfCond, align = Paint.Align.RIGHT, spacing = 0.18f)
        } else if (pagineCalcio() > 1) {
            text(c, "${paginaCalcio + 1}/${pagineCalcio()}  ◀ ▶", r.right - 24f, r.top + 29f, 10.5f, N.DIM, tfCond,
                align = Paint.Align.RIGHT, spacing = 0.15f)
        }
        // Se non lo stai guardando, il pannello sfoglia da solo le partite ogni 8 secondi
        if (riga != 3 && now - ultimoCambioPagina > 8_000 && pagineCalcio() > 1) {
            paginaCalcio = (paginaCalcio + 1) % pagineCalcio()
            ultimoCambioPagina = now
        }
        val larghezzaPagina = CARTE * (CARTA_W + CARTA_GAP)
        scrollCalcio = N.lerp(scrollCalcio, paginaCalcio * larghezzaPagina, 0.15f)
        c.save()
        c.clipRect(r.left + 12f, r.top, r.right - 12f, r.bottom)
        val oggi = fChiaveGiorno.format(java.util.Date())
        if (partite.isEmpty()) {
            text(c, "NESSUNA PARTITA NEI PROSSIMI GIORNI  ·  IN ATTESA DEI DATI", r.centerX() - scrollCalcio, r.top + 84f, 12f,
                N.DIM, tfCond, align = Paint.Align.CENTER, spacing = 0.2f)
        }
        partite.forEachIndexed { i, p ->
            val x = r.left + 14f + i * (CARTA_W + CARTA_GAP) - scrollCalcio
            if (x > r.right || x + CARTA_W < r.left) return@forEachIndexed
            disegnaPartita(c, RectF(x, r.top + 40f, x + CARTA_W, r.bottom - 12f), p, t, now, oggi)
        }
        if (classifica.isNotEmpty()) {
            val x0 = r.left + 14f + paginePartite() * larghezzaPagina - scrollCalcio
            if (x0 < r.right) disegnaClassifica(c, x0, r.top + 40f, r.right - r.left - 28f, t)
        }
        for (k in 0 until pagineFanta()) {
            val x0 = r.left + 14f + (paginePartite() + pagineClassifica() + k) * larghezzaPagina - scrollCalcio
            if (x0 < r.right && x0 + larghezzaPagina > r.left)
                disegnaFanta(c, fanta.drop(k * 20).take(20), x0, r.top + 40f, r.right - r.left - 28f, t)
        }
        c.restore()
    }

    /** 20 squadre su 4 colonne da 5: zona Champions, Europa e retrocessione colorate. */
    private fun disegnaClassifica(c: Canvas, x0: Float, y0: Float, larghezza: Float, t: Float) {
        val colW = (larghezza - 3 * 12f) / 4f
        val rigaH = 16f
        classifica.take(20).forEachIndexed { i, s ->
            val x = x0 + (i / 5) * (colW + 12f)
            val y = y0 + (i % 5) * rigaH
            val zona = when {
                s.pos <= 4 -> N.CYAN
                s.pos <= 6 -> N.AMBER
                s.pos >= 18 -> N.DOWN
                else -> N.withAlpha(N.DIM, 90)
            }
            pFill.reset(); pFill.isAntiAlias = true
            if (s.inCampo) {
                pFill.color = N.withAlpha(N.DOWN, (22 + 22 * (0.5f + 0.5f * sin(t * 3f))).toInt())
                c.drawRoundRect(x - 4f, y + 1f, x + colW + 2f, y + rigaH - 1f, 5f, 5f, pFill)
            }
            pFill.color = zona
            c.drawRect(x, y + 3f, x + 2.5f, y + rigaH - 3f, pFill)
            text(c, "${s.pos}", x + 22f, y + 12.5f, 11f, N.TEXT, tfMono, align = Paint.Align.RIGHT)
            // freccia se la partita in corso sta cambiando la posizione
            val mossa = s.posUfficiale - s.pos
            if (mossa != 0) text(c, if (mossa > 0) "▲" else "▼", x + 26f, y + 12f, 8f, if (mossa > 0) N.UP else N.DOWN, tfCond)
            text(c, s.nome.uppercase(Locale.ITALY).take(13), x + 38f, y + 12.5f, 11.5f,
                if (s.inCampo) N.GOLD else N.TEXT, tfCond, spacing = 0.05f)
            text(c, "${s.giocate}", x + colW - 66f, y + 12.5f, 10f, N.DIM, tfMono, align = Paint.Align.RIGHT)
            text(c, (if (s.diff > 0) "+" else "") + s.diff, x + colW - 34f, y + 12.5f, 10f, N.DIM, tfMono, align = Paint.Align.RIGHT)
            text(c, "${s.punti}", x + colW, y + 12.5f, 12f, if (s.inCampo) N.GOLD else N.CYAN, tfMono, align = Paint.Align.RIGHT)
        }
    }

    // ---------- paper trading, piccolo, nell'intestazione ----------
    private val pSpark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f; strokeJoin = Paint.Join.ROUND }
    private val pathSpark = Path()

    private fun disegnaPortafoglio(c: Canvas, p: Portafoglio, t: Float) {
        val x = 318f
        val tot = p.valore / p.capitale - 1
        val oggiPct = p.oggi / (p.valore - p.oggi)
        val col = if (tot >= 0) N.UP else N.DOWN
        pStroke.reset(); pStroke.isAntiAlias = true; pStroke.strokeWidth = 1f; pStroke.color = N.withAlpha(N.VIOLET, 120)
        c.drawLine(x - 16f, 42f, x - 16f, 98f, pStroke)
        text(c, "PAPER TRADING", x, 52f, 9.5f, N.DIM, tfCond, spacing = 0.25f)
        text(c, euro(p.valore), x, 77f, 21f, N.TEXT, tfLight)
        text(c, pct(tot), x, 94f, 11f, col, tfMono, glow = col)
        text(c, "OGGI " + pct(oggiPct), x + 66f, 94f, 9.5f, if (p.oggi >= 0) N.UP else N.DOWN, tfMono)

        // andamento dell'ultimo mese
        val s = p.storico
        if (s.size >= 2) {
            val l = x + 140f; val r = x + 262f; val top = 50f; val bot = 84f
            val mn = s.min(); val mx = s.max(); val span = (mx - mn).takeIf { it > 0 } ?: 1.0
            pathSpark.reset()
            s.forEachIndexed { i, v ->
                val px = l + (r - l) * i / (s.size - 1)
                val py = (bot - (bot - top) * ((v - mn) / span)).toFloat()
                if (i == 0) pathSpark.moveTo(px, py) else pathSpark.lineTo(px, py)
            }
            pSpark.color = N.withAlpha(col, 60); pSpark.strokeWidth = 4f; c.drawPath(pathSpark, pSpark)
            pSpark.color = col; pSpark.strokeWidth = 1.6f; c.drawPath(pathSpark, pSpark)
            val ly = (bot - (bot - top) * ((s.last() - mn) / span)).toFloat()
            glowDot(c, r, ly, 2.5f, col, 0.6f + 0.4f * sin(t * 3f))
            text(c, "1 MESE", r, 96f, 8.5f, N.DIM, tfCond, align = Paint.Align.RIGHT, spacing = 0.2f)
        }
    }

    private fun fmtBonus(b: Double) = if (b == Math.floor(b)) b.toInt().toString() else String.format(Locale.ITALY, "%.1f", b)

    /** La tua rosa: stato nelle probabili (o formazione ufficiale) e bonus/malus live. */
    private fun disegnaFanta(c: Canvas, lista: List<Giocatore>, x0: Float, y0: Float, larghezza: Float, t: Float) {
        val colW = (larghezza - 3 * 12f) / 4f
        val rigaH = 16f
        lista.forEachIndexed { i, g ->
            val x = x0 + (i / 5) * (colW + 12f)
            val y = y0 + (i % 5) * rigaH
            val giocaOra = g.live && g.inCampo
            val colStato = when (g.stato) {
                StatoFanta.TITOLARE -> N.UP
                StatoFanta.BALLOTTAGGIO -> N.AMBER
                StatoFanta.PANCHINA -> N.DIM
                StatoFanta.INDISPONIBILE, StatoFanta.SQUALIFICATO -> N.DOWN
                StatoFanta.SCONOSCIUTO -> N.withAlpha(N.DIM, 90)
            }
            pFill.reset(); pFill.isAntiAlias = true
            if (giocaOra) {
                pFill.color = N.withAlpha(N.GOLD, (18 + 22 * (0.5f + 0.5f * sin(t * 3f))).toInt())
                c.drawRoundRect(x - 4f, y + 1f, x + colW + 2f, y + rigaH - 1f, 5f, 5f, pFill)
            }
            pFill.color = colStato
            c.drawRect(x, y + 3f, x + 2.5f, y + rigaH - 3f, pFill)
            val nome = g.nome.uppercase(Locale.ITALY).take(13)
            text(c, nome, x + 9f, y + 12.5f, 11.5f, if (giocaOra) N.GOLD else if (g.stato == StatoFanta.SCONOSCIUTO) N.DIM else N.TEXT,
                tfCond, spacing = 0.05f)
            if (g.squadra.isNotEmpty())
                text(c, FantaClient.sigla(g.squadra), x + 13f + misura(nome, 11.5f, tfCond, 0.05f), y + 12f, 9f, N.DIM, tfCond, spacing = 0.1f)

            val destra = x + colW
            if ((g.live || g.finita) && g.inCampo) {
                val col = when { g.bonus > 0 -> N.GOLD; g.bonus < 0 -> N.DOWN; else -> N.TEXT }
                val b = (if (g.bonus > 0) "+" else "") + fmtBonus(g.bonus)
                text(c, b, destra, y + 12.5f, 12f, col, tfMono, align = Paint.Align.RIGHT)
                if (g.eventi.isNotEmpty())
                    text(c, g.eventi, destra - misura(b, 12f, tfMono) - 6f, y + 12f, 9.5f, N.TEXT, tfCond, align = Paint.Align.RIGHT)
                if (g.live) glowDot(c, destra - misura(b, 12f, tfMono) - 8f - misura(g.eventi, 9.5f, tfCond) - 6f, y + 8.5f, 2f, N.DOWN,
                    0.5f + 0.5f * sin(t * 5f))
            } else {
                val etichetta = when (g.stato) {
                    StatoFanta.TITOLARE -> if (g.ufficiale) "✓ TIT" else "TIT"
                    StatoFanta.BALLOTTAGGIO -> g.nota.ifEmpty { "50%" }
                    StatoFanta.PANCHINA -> if (g.finita) "S.V." else if (g.ufficiale) "✓ PAN" else "PAN"
                    StatoFanta.INDISPONIBILE -> "OUT"
                    StatoFanta.SQUALIFICATO -> "SQUAL"
                    StatoFanta.SCONOSCIUTO -> "?"
                }
                text(c, etichetta, destra, y + 12.5f, 10f, colStato, tfMono, align = Paint.Align.RIGHT)
            }
        }
    }

    private fun disegnaPartita(c: Canvas, r: RectF, p: Partita, t: Float, now: Long, oggi: String) {
        val live = p.stato == StatoPartita.LIVE
        val gol = (now - (golAt[p.id] ?: -100_000L)) < 20_000
        val colLega = if (p.lega == "CHAMPIONS") N.CYAN else N.AMBER
        pFill.reset(); pFill.isAntiAlias = true
        pFill.color = N.withAlpha(0xFF0A0418.toInt(), 170)
        c.drawRoundRect(r, 10f, 10f, pFill)
        if (live || gol) {
            val pulse = 0.5f + 0.5f * sin(t * (if (gol) 9f else 3f))
            val col = if (gol) N.GOLD else N.DOWN
            pFill.color = N.withAlpha(col, (18 + 30 * pulse).toInt())
            c.drawRoundRect(r, 10f, 10f, pFill)
            pStroke.reset(); pStroke.isAntiAlias = true; pStroke.style = Paint.Style.STROKE
            pStroke.strokeWidth = if (gol) 2.5f else 1.4f; pStroke.color = N.withAlpha(col, (120 + 135 * pulse).toInt())
            c.drawRoundRect(r, 10f, 10f, pStroke)
        } else {
            pStroke.reset(); pStroke.isAntiAlias = true; pStroke.style = Paint.Style.STROKE
            pStroke.strokeWidth = 1f; pStroke.color = N.withAlpha(colLega, 70)
            c.drawRoundRect(r, 10f, 10f, pStroke)
        }
        // Riga in alto: competizione e stato
        pFill.color = colLega
        c.drawRect(r.left, r.top + 8f, r.left + 3f, r.top + 22f, pFill)
        text(c, if (p.lega == "CHAMPIONS") "UCL" else "SERIE A", r.left + 10f, r.top + 19f, 9.5f, colLega, tfCond, spacing = 0.15f)
        val stato: String
        val colStato: Int
        when (p.stato) {
            StatoPartita.LIVE -> { stato = if (gol) "GOL!" else p.dettaglio.ifEmpty { "LIVE" }; colStato = if (gol) N.GOLD else N.DOWN }
            StatoPartita.FINITA -> { stato = "FINALE"; colStato = N.DIM }
            StatoPartita.PRIMA -> {
                val d = java.util.Date(p.inizio)
                stato = if (fChiaveGiorno.format(d) == oggi) "OGGI " + fOraPartita.format(d)
                    else fGiornoPartita.format(d).uppercase(Locale.ITALY)
                colStato = N.TEXT
            }
        }
        if (live && !gol) glowDot(c, r.right - 12f - misura(stato, 10f, tfMono) - 8f, r.top + 15.5f, 2.5f, N.DOWN, 0.5f + 0.5f * sin(t * 5f))
        text(c, stato, r.right - 10f, r.top + 19f, 10f, colStato, tfMono, align = Paint.Align.RIGHT)

        // Squadre e punteggio (la vincente in evidenza a fine partita)
        val gc = p.golCasa; val go = p.golOspite
        val vinceCasa = p.stato == StatoPartita.FINITA && gc != null && go != null && gc > go
        val vinceOsp = p.stato == StatoPartita.FINITA && gc != null && go != null && go > gc
        fun riga(nome: String, gol: Int?, y: Float, evidenza: Boolean, perde: Boolean) {
            val col = if (perde) N.DIM else N.TEXT
            text(c, nome.uppercase(Locale.ITALY).take(14), r.left + 10f, y, 12.5f, col, tfCond, spacing = 0.06f,
                glow = if (evidenza) N.MAGENTA else 0)
            text(c, gol?.toString() ?: "–", r.right - 10f, y, 15f, if (live) N.GOLD else col, tfMono, align = Paint.Align.RIGHT)
        }
        riga(p.casa, gc, r.top + 40f, vinceCasa, vinceOsp)
        riga(p.ospite, go, r.top + 60f, vinceOsp, vinceCasa)
    }

    private fun titoloRiga(c: Canvas, s: String, y: Float, extra: String?) {
        pFill.reset(); pFill.isAntiAlias = true; pFill.color = N.CYAN
        c.drawRect(40f, y - 8f, 46f, y - 2f, pFill)
        text(c, s, 54f, y, 11f, N.DIM, tfCond, spacing = 0.25f)
        if (extra != null) text(c, extra, 54f + misura(s, 11f, tfCond, 0.25f) + 10f, y, 11f, N.CYAN, tfMono)
    }

    // ---------- tessera di un'app ----------
    private fun disegnaApp(c: Canvas, base: RectF, v: Voce, t: Float) {
        val f = v.focus
        val r = RectF(base).apply { val dx = width() * 0.05f * f; val dy = height() * 0.05f * f; inset(-dx, -dy) }

        if (f > 0.02f) {
            pFill.reset(); pFill.isAntiAlias = true
            pFill.color = N.withAlpha(v.colore, (40 * f).toInt())
            c.drawRoundRect(r.left - 18f, r.top - 14f, r.right + 18f, r.bottom + 22f, 26f, 26f, pFill)
            pFill.color = N.withAlpha(v.colore, (70 * f).toInt())
            c.drawRoundRect(r.left - 7f, r.top - 6f, r.right + 7f, r.bottom + 10f, 18f, 18f, pFill)
        }

        val p = v.paint
        if (p != null && v.banner != null) {
            matrice.setRectToRect(RectF(0f, 0f, v.banner.width.toFloat(), v.banner.height.toFloat()), r, Matrix.ScaleToFit.FILL)
            p.shader.setLocalMatrix(matrice)
            c.drawRoundRect(r, 12f, 12f, p)
        }
        if (!v.haBanner) {
            text(c, v.etichetta.uppercase(Locale.ITALY).take(18), r.centerX(), r.bottom - 14f, 12f, N.TEXT, tfCond,
                align = Paint.Align.CENTER, spacing = 0.12f)
        }

        // Le tessere non selezionate restano un po' in ombra
        pFill.reset(); pFill.isAntiAlias = true; pFill.color = N.withAlpha(0xFF000000.toInt(), (120 * (1f - f)).toInt())
        c.drawRoundRect(r, 12f, 12f, pFill)
        pStroke.reset(); pStroke.isAntiAlias = true; pStroke.style = Paint.Style.STROKE; pStroke.strokeWidth = 1f
        pStroke.color = N.withAlpha(N.TEXT, 40)
        c.drawRoundRect(r, 12f, 12f, pStroke)

        // Riflesso di luce che attraversa la tessera selezionata
        if (f > 0.5f) {
            clip.reset(); clip.addRoundRect(r, 12f, 12f, Path.Direction.CW)
            c.save()
            c.clipPath(clip)
            val ciclo = (t % 3.2f) / 3.2f
            c.translate(r.left - 140f + ciclo * (r.width() + 280f), r.top)
            c.skew(-0.35f, 0f)
            pLuce.alpha = (255 * (f - 0.5f) * 2f).toInt()
            c.drawRect(0f, 0f, 90f, r.height(), pLuce)
            c.restore()
        }
    }

    private fun icona(c: Canvas, tipo: Int, cx: Float, cy: Float, s: Float, col: Int, t: Float, f: Float) {
        when (tipo) {
            ICONA_TERMINALE -> {
                val p = Path().apply {
                    moveTo(cx - s * 0.5f, cy + s * 0.3f); lineTo(cx - s * 0.2f, cy)
                    lineTo(cx + s * 0.02f, cy + s * 0.15f); lineTo(cx + s * 0.45f, cy - s * 0.32f)
                }
                stroke(c, p, col, 2.6f, glow = true)
                glowDot(c, cx + s * 0.45f, cy - s * 0.32f, 3f, col, 0.6f + 0.4f * sin(t * 4f))
            }
            ICONA_IMPOSTAZIONI -> {
                c.save(); c.rotate(t * (10f + 60f * f), cx, cy)
                pStroke.reset(); pStroke.isAntiAlias = true; pStroke.style = Paint.Style.STROKE
                pStroke.strokeCap = Paint.Cap.ROUND
                for (k in 0 until 8) {
                    val a = (PI / 4 * k).toFloat()
                    pStroke.strokeWidth = s * 0.16f; pStroke.color = col
                    c.drawLine(cx + cos(a) * s * 0.36f, cy + sin(a) * s * 0.36f, cx + cos(a) * s * 0.5f, cy + sin(a) * s * 0.5f, pStroke)
                }
                pStroke.strokeWidth = s * 0.1f
                c.drawCircle(cx, cy, s * 0.3f, pStroke)
                c.restore()
                glowDot(c, cx, cy, s * 0.08f, col, 1f)
            }
            ICONA_WIFI -> {
                pStroke.reset(); pStroke.isAntiAlias = true; pStroke.style = Paint.Style.STROKE
                pStroke.strokeCap = Paint.Cap.ROUND; pStroke.strokeWidth = 2.6f
                val oy = cy + s * 0.3f
                for (k in 1..3) {
                    val r = s * 0.2f * k
                    val onda = ((t * 1.5f) % 3f).toInt() + 1
                    pStroke.color = N.withAlpha(col, if (k == onda) 255 else 130)
                    c.drawArc(cx - r, oy - r, cx + r, oy + r, 225f, 90f, false, pStroke)
                }
                glowDot(c, cx, oy, 2.8f, col, 1f)
            }
            ICONA_GRIGLIA -> {
                pFill.reset(); pFill.isAntiAlias = true
                val q = s * 0.36f; val g = s * 0.1f
                for (k in 0 until 4) {
                    val x = cx - q - g / 2 + (k % 2) * (q + g)
                    val y = cy - q - g / 2 + (k / 2) * (q + g)
                    pFill.color = N.withAlpha(N.ACCENTI[k], 230)
                    c.drawRoundRect(x, y, x + q, y + q, 4f, 4f, pFill)
                }
            }
        }
    }

    // ---------- cornice al neon ----------
    private fun disegnaCornice(c: Canvas, t: Float, now: Long) {
        val r = cornice
        matrice.reset()
        matrice.setRotate(t * 110f)
        matrice.postTranslate(r.centerX(), r.centerY())
        pCornice.shader.setLocalMatrix(matrice)
        val boost = (1f - (now - attivaAt) / 400f).coerceIn(0f, 1f) // lampo quando premi OK
        val raggio = when (riga) { 0 -> 24f; 2 -> 16f; else -> 18f }
        for ((w, a) in arrayOf(14f to 30, 7f to 80, 2.6f to 255)) {
            pCornice.strokeWidth = w * (1f + boost)
            pCornice.alpha = (a * (0.85f + 0.15f * sin(t * 3f)) + boost * 60).toInt().coerceAtMost(255)
            c.drawRoundRect(r, raggio, raggio, pCornice)
        }
    }

    // ---------- widget meteo ----------
    private fun disegnaMeteo(c: Canvas, r: RectF, t: Float) {
        pannello(c, r.left, r.top, r.right, r.bottom, "METEO  ·  ${MeteoClient.LUOGO}")
        val m = meteo
        if (m == null) {
            text(c, "IN ATTESA DEI DATI…", r.centerX(), r.centerY() + 12f, 12f, N.DIM, tfCond, align = Paint.Align.CENTER, spacing = 0.25f)
            return
        }
        val a = m.attuale
        iconaMeteo(c, a.codice, r.left + 72f, r.top + 92f, 84f, t)
        text(c, "${a.temp}°", r.left + 130f, r.top + 106f, 58f, N.TEXT, tfThin, glow = N.CYAN)
        text(c, descriviMeteo(a.codice), r.left + 134f, r.top + 132f, 12f, N.CYAN, tfCond, spacing = 0.15f)
        text(c, "MIN ${a.min}°  MAX ${a.max}°", r.left + 134f, r.top + 150f, 10.5f, N.DIM, tfMono)

        pStroke.reset(); pStroke.isAntiAlias = true; pStroke.strokeWidth = 1f; pStroke.color = N.withAlpha(N.VIOLET, 110)
        c.drawLine(r.left + 254f, r.top + 42f, r.left + 254f, r.bottom - 16f, pStroke)
        m.giorni.drop(1).take(3).forEachIndexed { i, g ->
            val y = r.top + 56f + i * 34f
            val giorno = try { fGiorno.format(fIso.parse(g.data)!!).uppercase(Locale.ITALY).take(3) } catch (_: Exception) { "—" }
            text(c, giorno, r.left + 268f, y + 4f, 11f, N.DIM, tfCond, spacing = 0.15f)
            iconaMeteo(c, g.codice, r.left + 318f, y - 2f, 26f, t)
            text(c, "${g.max}°/${g.min}°", r.right - 16f, y + 4f, 11f, N.TEXT, tfMono, align = Paint.Align.RIGHT)
        }
    }

    // ---------- widget notizie ----------
    private val fOraNotizia = SimpleDateFormat("HH:mm", Locale.ITALY)

    private fun disegnaNotizie(c: Canvas, r: RectF, t: Float, now: Long) {
        pannello(c, r.left, r.top, r.right, r.bottom, "ULTIM'ORA  ·  ${NotizieClient.FONTE}")
        if (notizie.isEmpty()) {
            text(c, "IN ATTESA DELLE NOTIZIE…", r.centerX(), r.centerY() + 12f, 12f, N.DIM, tfCond, align = Paint.Align.CENTER, spacing = 0.25f)
            return
        }
        // Una notizia ogni 9 secondi; se il widget è selezionato si ferma, così puoi leggerla
        val durata = 9_000L
        val selezionato = riga == 1 && colonna[1] == 1
        if (cambioNotiziaAt == 0L) cambioNotiziaAt = now
        if (selezionato) cambioNotiziaAt = now - (now - cambioNotiziaAt).coerceAtMost(durata - 1)
        else if (now - cambioNotiziaAt > durata) {
            indiceNotizia = (indiceNotizia + 1) % notizie.size
            cambioNotiziaAt = now
        }
        val n = notizie[indiceNotizia]
        val entrata = N.ease((now - cambioNotiziaAt) / 450f)

        if (n.ora > 0) text(c, fOraNotizia.format(java.util.Date(n.ora)), r.right - 24f, r.top + 29f, 11f, N.MAGENTA, tfMono,
            align = Paint.Align.RIGHT)
        text(c, "${indiceNotizia + 1}/${notizie.size}", r.right - 70f, r.top + 29f, 10f, N.DIM, tfMono, align = Paint.Align.RIGHT)

        // Titolo su tre righe, che entra scorrendo da destra
        val righe = aCapo(n.titolo, 16.5f, tfCond, r.width() - 48f, 3, 0.02f)
        val dx = (1f - entrata) * 40f
        val alpha = (255 * entrata).toInt()
        righe.forEachIndexed { i, s ->
            text(c, s, r.left + 24f + dx, r.top + 62f + i * 23f, 16.5f, N.withAlpha(N.TEXT, alpha), tfCond, spacing = 0.02f,
                glow = if (i == 0) N.MAGENTA else 0)
        }

        // Barra del tempo che manca alla prossima notizia
        val prog = ((now - cambioNotiziaAt).toFloat() / durata).coerceIn(0f, 1f)
        pStroke.reset(); pStroke.isAntiAlias = true; pStroke.strokeWidth = 2f; pStroke.strokeCap = Paint.Cap.ROUND
        pStroke.color = N.withAlpha(N.DIM, 50)
        c.drawLine(r.left + 24f, r.bottom - 30f, r.right - 24f, r.bottom - 30f, pStroke)
        pStroke.color = if (selezionato) N.GOLD else N.MAGENTA
        c.drawLine(r.left + 24f, r.bottom - 30f, r.left + 24f + (r.width() - 48f) * prog, r.bottom - 30f, pStroke)

        val testoBasso = if (selezionato) "OK  ▸  LEGGI L'ARTICOLO"
            else "PROSSIMA  ▸  " + notizie[(indiceNotizia + 1) % notizie.size].titolo
        val riga1 = aCapo(testoBasso, 10.5f, tfCond, r.width() - 48f, 1, 0.08f).firstOrNull() ?: ""
        text(c, riga1.uppercase(Locale.ITALY), r.left + 24f, r.bottom - 12f, 10.5f, if (selezionato) N.GOLD else N.DIM, tfCond, spacing = 0.08f)
    }

    // ---------- widget TERRA LIVE: le foto dei satelliti, a rotazione ----------
    private val discoTerra = Path()
    private val fOraFoto = SimpleDateFormat("HH:mm", Locale.ITALY)
    private val pAnelloTerra = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.2f; color = N.withAlpha(N.CYAN, 150)
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(3f, 9f), 0f)
    }

    private fun disegnaFoto(c: Canvas, f: Foto, cx: Float, cy: Float, raggio: Float, alpha: Int) {
        val b = f.img.bitmap
        // il disco del pianeta occupa quasi tutta l'immagine: lo allineo al cerchio del widget
        val lato = raggio * 2.04f
        matrice.setRectToRect(RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()),
            RectF(cx - lato / 2, cy - lato / 2, cx + lato / 2, cy + lato / 2), Matrix.ScaleToFit.FILL)
        f.paint.shader.setLocalMatrix(matrice)
        f.paint.alpha = alpha
        c.drawCircle(cx, cy, raggio, f.paint)
    }

    private fun disegnaTerra(c: Canvas, r: RectF, t: Float, now: Long) {
        pannello(c, r.left, r.top, r.right, r.bottom, "TERRA LIVE  ·  DALLO SPAZIO")
        val cx = r.left + 88f; val cy = r.top + 100f; val R = 60f

        // Atmosfera
        pFill.reset(); pFill.isAntiAlias = true
        pFill.color = N.withAlpha(N.CYAN, 20); c.drawCircle(cx, cy, R + 13f, pFill)
        pFill.color = N.withAlpha(N.CYAN, 45); c.drawCircle(cx, cy, R + 5f, pFill)
        pFill.color = 0xFF05030C.toInt(); c.drawCircle(cx, cy, R, pFill)

        val lista = foto.values.toList()
        if (lista.isEmpty()) {
            c.save(); c.rotate(t * 60f, cx, cy)
            pStroke.reset(); pStroke.isAntiAlias = true; pStroke.style = Paint.Style.STROKE
            pStroke.strokeWidth = 2.5f; pStroke.strokeCap = Paint.Cap.ROUND; pStroke.color = N.CYAN
            c.drawArc(cx - R * 0.6f, cy - R * 0.6f, cx + R * 0.6f, cy + R * 0.6f, 0f, 100f, false, pStroke)
            c.restore()
            text(c, "COLLEGAMENTO AI SATELLITI…", r.left + 172f, r.centerY() + 10f, 10.5f, N.DIM, tfCond, spacing = 0.15f)
            return
        }

        // Una metà del pianeta ogni 15 secondi, con dissolvenza
        if (cambioFotoAt == 0L) cambioFotoAt = now
        if (lista.size > 1 && now - cambioFotoAt > 15_000) {
            fotoPrima = lista.getOrNull(indiceFoto % lista.size)
            indiceFoto = (indiceFoto + 1) % lista.size
            cambioFotoAt = now
        }
        val f = lista[indiceFoto % lista.size]
        val dissolvenza = ((now - cambioFotoAt) / 900f).coerceIn(0f, 1f)
        fotoPrima?.takeIf { dissolvenza < 1f && it !== f }?.let { disegnaFoto(c, it, cx, cy, R, (255 * (1f - dissolvenza)).toInt()) }
        disegnaFoto(c, f, cx, cy, R, (255 * dissolvenza).toInt().coerceAtLeast(if (fotoPrima == null) 255 else 0))

        // Linea di scansione che attraversa il pianeta
        discoTerra.reset(); discoTerra.addCircle(cx, cy, R, Path.Direction.CW)
        c.save(); c.clipPath(discoTerra)
        val sy = cy - R + ((t % 4f) / 4f) * 2 * R
        pStroke.reset(); pStroke.isAntiAlias = true; pStroke.strokeWidth = 1.2f; pStroke.color = N.withAlpha(N.CYAN, 140)
        c.drawLine(cx - R, sy, cx + R, sy, pStroke)
        pFill.color = N.withAlpha(N.CYAN, 22); c.drawRect(cx - R, sy - 14f, cx + R, sy, pFill)
        c.restore()

        // Bordo luminoso e anello HUD che ruota
        pStroke.reset(); pStroke.isAntiAlias = true; pStroke.style = Paint.Style.STROKE
        pStroke.strokeWidth = 1.5f; pStroke.color = N.withAlpha(N.CYAN, 200)
        c.drawCircle(cx, cy, R, pStroke)
        c.save(); c.rotate(t * 14f, cx, cy); c.drawCircle(cx, cy, R + 9f, pAnelloTerra); c.restore()

        // Indicatore "live" e pallini dei satelliti
        val xLive = r.right - 30f - lista.size * 9f
        glowDot(c, xLive - 38f, r.top + 25f, 3f, N.DOWN, 0.5f + 0.5f * sin(t * 4f))
        text(c, "LIVE", xLive, r.top + 29f, 10.5f, N.DOWN, tfCond, align = Paint.Align.RIGHT, spacing = 0.2f)
        lista.forEachIndexed { k, _ ->
            pFill.color = if (k == indiceFoto % lista.size) N.CYAN else N.withAlpha(N.DIM, 120)
            c.drawCircle(r.right - 20f - (lista.size - 1 - k) * 9f, r.top + 25.5f, 2.6f, pFill)
        }

        val x = r.left + 172f
        val minuti = ((System.currentTimeMillis() - f.img.scattata) / 60_000).coerceAtLeast(0)
        text(c, f.img.sat.zona, x, r.top + 60f, 14f, N.TEXT, tfCond, spacing = 0.08f, glow = N.CYAN)
        text(c, f.img.sat.nome, x, r.top + 78f, 10.5f, N.CYAN, tfMono)
        text(c, "SCATTATA", x, r.top + 104f, 9.5f, N.DIM, tfCond, spacing = 0.2f)
        text(c, "${fOraFoto.format(java.util.Date(f.img.scattata))}  ·  $minuti MIN FA", x, r.top + 120f, 12f, N.GOLD, tfMono)
        text(c, "DA 35.786 KM  ·  CIRA/RAMMB", x, r.bottom - 14f, 9f, N.DIM, tfCond, spacing = 0.12f)
    }

    // ---------- barra in basso ----------
    private fun disegnaPiede(c: Canvas, t: Float, now: Long) {
        pFill.reset(); pFill.isAntiAlias = true; pFill.color = N.PANEL
        c.drawRoundRect(40f, 640f, 1240f, 690f, 10f, 10f, pFill)
        val gol = avvisoGol?.takeIf { now - avvisoGolAt < 25_000 }
        if (gol != null) {
            // Avviso gol: la barra si accende d'oro
            val pulse = 0.5f + 0.5f * sin(t * 8f)
            pFill.color = N.withAlpha(N.GOLD, (40 + 50 * pulse).toInt())
            c.drawRoundRect(40f, 640f, 1240f, 690f, 10f, 10f, pFill)
        }
        pBordo.alpha = 90
        c.drawRoundRect(40f, 640f, 1240f, 690f, 10f, 10f, pBordo)
        glowDot(c, 62f, 665f, 4.5f, N.MAGENTA, 0.5f + 0.5f * sin(t * 3f))
        text(c, "ORBITA OS", 76f, 670f, 13f, N.TEXT, tfCond, spacing = 0.3f)
        text(c, "◆ $nomeFase", 176f, 670f, 11f, N.AMBER, tfCond, spacing = 0.2f)
        if (gol != null) {
            text(c, gol.uppercase(Locale.ITALY), 640f, 672f, 17f, N.GOLD, tfCond, align = Paint.Align.CENTER,
                spacing = 0.18f, glow = N.MAGENTA)
        } else voceCorrente()?.let {
            text(c, it.etichetta.uppercase(Locale.ITALY), 640f, 671f, 15f, it.colore, tfCond, align = Paint.Align.CENTER,
                spacing = 0.25f, glow = it.colore)
        }
        text(c, if (riga == 3) "◀ ▶  SFOGLIA     ●  OK  APRI DAZN" else "◀ ▶ ▲ ▼  NAVIGA     ●  OK  APRI",
            1220f, 670f, 11f, N.DIM, tfCond, align = Paint.Align.RIGHT, spacing = 0.2f)
    }
}
