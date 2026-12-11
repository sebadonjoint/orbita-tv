package dev.orbita.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Palette e funzioni di colore condivise. */
object N {
    const val W = 1280f
    const val H = 720f
    const val HORIZON = 452f

    // Tema SYNTHWAVE: rosa elettrico, arancio tramonto, viola, con un tocco di ciano
    const val CYAN = 0xFF2DE2E6.toInt()
    const val MAGENTA = 0xFFFF2E88.toInt()
    const val VIOLET = 0xFF9B4DFF.toInt()
    const val UP = 0xFF3DFFA8.toInt()
    const val DOWN = 0xFFFF4D6D.toInt()
    const val AMBER = 0xFFFF9F1C.toInt()
    const val GOLD = 0xFFFFD34D.toInt()
    const val TEXT = 0xFFFFF0F7.toInt()
    const val DIM = 0xFF9A86B8.toInt()
    const val PANEL = 0xA0140A2A.toInt()

    val ACCENTI = intArrayOf(CYAN, MAGENTA, VIOLET, AMBER)

    /** Solo per prove: se ≥ 0 il cielo usa quest'ora invece di quella reale (impostabile da adb). */
    @JvmStatic var oraTest: Float = -1f

    fun withAlpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)
    fun ease(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).pow(3)
    fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f
    fun lerpColor(a: Int, b: Int, f: Float): Int = Color.rgb(
        lerp(Color.red(a).toFloat(), Color.red(b).toFloat(), f).toInt(),
        lerp(Color.green(a).toFloat(), Color.green(b).toFloat(), f).toInt(),
        lerp(Color.blue(a).toFloat(), Color.blue(b).toFloat(), f).toInt(),
    )
}

/**
 * Base grafica di ORBITA: sfondo spaziale animato, luci (aurora, particelle, tinta dinamica),
 * intestazione con orologio e meteo, e le primitive "al neon".
 * Tutto è disegnato in coordinate fisse 1280×720, scalate allo schermo reale.
 */
open class NeonView(ctx: Context) : View(ctx) {

    // ---------- font ----------
    protected val tfThin: Typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
    protected val tfLight: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    protected val tfCond: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    protected val tfMono: Typeface = Typeface.MONOSPACE

    // ---------- pennelli ----------
    protected val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val pStroke = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val pText = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    protected val tratteggio = DashPathEffect(floatArrayOf(2f, 6f), 0f)

    // ---------- cielo che segue l'ora del giorno ----------
    /** Un "momento" della giornata: colori del cielo, del sole, della griglia e quanto attenuare le luci. */
    private class Fase(
        val ora: Float, val nome: String, val alto: Int, val basso: Int,
        val sole1: Int, val sole2: Int, val soleY: Float, val griglia: Int, val buio: Float,
    )
    private val fasi = listOf(
        Fase(0f, "NOTTE", 0xFF04020C.toInt(), 0xFF170A2E.toInt(), N.GOLD, N.MAGENTA, N.HORIZON + 240f, 0xFF5A2CB0.toInt(), 0.30f),
        Fase(5.5f, "ALBA", 0xFF120A30.toInt(), 0xFF7A2E6E.toInt(), 0xFFFFB86B.toInt(), N.MAGENTA, N.HORIZON + 70f, 0xFFB04DFF.toInt(), 0.12f),
        Fase(7.5f, "MATTINA", 0xFF1A1450.toInt(), 0xFFFF7A8A.toInt(), 0xFFFFE08A.toInt(), 0xFFFF6FB5.toInt(), N.HORIZON - 55f, 0xFFFF6FB5.toInt(), 0f),
        Fase(12f, "GIORNO", 0xFF221A66.toInt(), 0xFF8E4FD0.toInt(), 0xFFFFF1A8.toInt(), 0xFFFF8FC8.toInt(), N.HORIZON - 120f, 0xFFC07CFF.toInt(), 0f),
        Fase(17f, "TRAMONTO", 0xFF14062E.toInt(), 0xFFFF2E88.toInt(), N.GOLD, N.MAGENTA, N.HORIZON - 45f, N.MAGENTA, 0f),
        Fase(19.5f, "SERA", 0xFF0C0420.toInt(), 0xFF6A1460.toInt(), N.AMBER, N.MAGENTA, N.HORIZON + 60f, 0xFFB02CFF.toInt(), 0.10f),
        Fase(22f, "NOTTE", 0xFF05020E.toInt(), 0xFF1A0A30.toInt(), N.GOLD, N.MAGENTA, N.HORIZON + 240f, 0xFF5A2CB0.toInt(), 0.26f),
        Fase(24f, "NOTTE", 0xFF04020C.toInt(), 0xFF170A2E.toInt(), N.GOLD, N.MAGENTA, N.HORIZON + 240f, 0xFF5A2CB0.toInt(), 0.30f),
    )
    /** Nome del momento della giornata, per mostrarlo nell'interfaccia. */
    protected var nomeFase = ""
    private var cieloAlto = 0; private var cieloBasso = 0
    private var sole1 = 0; private var sole2 = 0; private var soleY = 0f
    private var coloreGriglia = N.VIOLET
    private var buio = 0f
    private var ultimoCielo = -1L
    private val pCielo = Paint()
    private val pSuolo = Paint()
    private val pSole = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pAloneSole = Paint(Paint.ANTI_ALIAS_FLAG)
    private val SOLE_R = 165f
    private val solePath = Path()
    private val montagne = Path().apply {
        // Profilo delle montagne a sinistra e a destra dell'orizzonte
        val sx = floatArrayOf(0f, 60f, 130f, 190f, 260f, 330f, 390f, 470f)
        val sh = floatArrayOf(70f, 120f, 75f, 140f, 90f, 105f, 40f, 0f)
        moveTo(0f, N.HORIZON)
        for (i in sx.indices) lineTo(sx[i], N.HORIZON - sh[i])
        lineTo(470f, N.HORIZON); close()
        val dx = floatArrayOf(810f, 880f, 950f, 1010f, 1080f, 1150f, 1220f, 1280f)
        val dh = floatArrayOf(0f, 55f, 110f, 70f, 150f, 85f, 125f, 80f)
        moveTo(810f, N.HORIZON)
        for (i in dx.indices) lineTo(dx[i], N.HORIZON - dh[i])
        lineTo(1280f, N.HORIZON); close()
    }

    private fun aggiornaCielo() {
        val ms = System.currentTimeMillis()
        if (ms - ultimoCielo < 20_000 && N.oraTest < 0) return // i colori cambiano lentamente: basta ricalcolarli ogni 20 s
        ultimoCielo = ms
        val cal = java.util.Calendar.getInstance()
        val ora = if (N.oraTest >= 0) N.oraTest
            else cal.get(java.util.Calendar.HOUR_OF_DAY) + cal.get(java.util.Calendar.MINUTE) / 60f
        val i = fasi.indexOfLast { it.ora <= ora }.coerceIn(0, fasi.size - 2)
        val a = fasi[i]; val b = fasi[i + 1]
        // Passaggio graduale tra le due fasi, concentrato nell'ultima ora prima della successiva
        val inizioTransizione = (b.ora - 1f).coerceAtLeast(a.ora)
        val f = ((ora - inizioTransizione) / (b.ora - inizioTransizione)).coerceIn(0f, 1f)
        nomeFase = if (f > 0.5f) b.nome else a.nome
        cieloAlto = N.lerpColor(a.alto, b.alto, f); cieloBasso = N.lerpColor(a.basso, b.basso, f)
        sole1 = N.lerpColor(a.sole1, b.sole1, f); sole2 = N.lerpColor(a.sole2, b.sole2, f)
        soleY = N.lerp(a.soleY, b.soleY, f)
        coloreGriglia = N.lerpColor(a.griglia, b.griglia, f)
        buio = N.lerp(a.buio, b.buio, f)

        pCielo.shader = LinearGradient(0f, 0f, 0f, N.HORIZON, cieloAlto, cieloBasso, Shader.TileMode.CLAMP)
        pSuolo.shader = LinearGradient(0f, N.HORIZON, 0f, N.H,
            N.lerpColor(cieloBasso, Color.BLACK, 0.7f), 0xFF05020C.toInt(), Shader.TileMode.CLAMP)
        pSole.shader = LinearGradient(0f, soleY - SOLE_R, 0f, soleY + SOLE_R * 0.6f, sole1, sole2, Shader.TileMode.CLAMP)
        pAloneSole.shader = RadialGradient(640f, soleY, SOLE_R * 2.3f,
            N.withAlpha(sole2, 0x66), N.withAlpha(sole2, 0), Shader.TileMode.CLAMP)
        solePath.reset(); solePath.addCircle(640f, soleY, SOLE_R, Path.Direction.CW)
    }

    private val nebulose = listOf(
        floatArrayOf(1090f, 80f, 560f) to N.MAGENTA,
        floatArrayOf(110f, 720f, 620f) to N.CYAN,
    ).map { (pos, col) ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(pos[0], pos[1], pos[2], N.withAlpha(col, 0x38), N.withAlpha(col, 0), Shader.TileMode.CLAMP)
        } to pos
    }
    protected val pBordo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.2f
        shader = LinearGradient(0f, 0f, N.W, N.H, intArrayOf(N.CYAN, N.VIOLET, N.MAGENTA), null, Shader.TileMode.CLAMP)
    }
    private val pSeparatore = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.5f
        shader = LinearGradient(40f, 0f, 1240f, 0f,
            intArrayOf(N.CYAN, N.MAGENTA, N.withAlpha(N.MAGENTA, 0)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
    }
    private val pScan = Paint().apply {
        shader = LinearGradient(0f, 0f, 0f, 140f,
            intArrayOf(N.withAlpha(N.CYAN, 0), N.withAlpha(N.CYAN, 16), N.withAlpha(N.CYAN, 0)), null, Shader.TileMode.CLAMP)
    }
    private val shOrologio = LinearGradient(1060f, 0f, 1200f, 0f, N.CYAN, N.VIOLET, Shader.TileMode.CLAMP)

    // ---------- tinta dinamica: un grande alone che prende il colore di ciò che è selezionato ----------
    protected var tintaTarget = N.VIOLET
    private var tinta = N.VIOLET
    private var tintaFiltro = -1
    private val pTinta = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(640f, 500f, 760f, Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        alpha = 60
    }

    // ---------- aurora ----------
    protected var aurora = false
    private val auroraPath = Path()
    private val pAurora = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        shader = LinearGradient(0f, 0f, N.W, 0f,
            intArrayOf(N.withAlpha(N.CYAN, 0), N.CYAN, N.VIOLET, N.MAGENTA, N.withAlpha(N.MAGENTA, 0)), null, Shader.TileMode.CLAMP)
    }

    // ---------- stelle e particelle ----------
    private val nStelle = 90
    private val sx = FloatArray(nStelle); private val sy = FloatArray(nStelle)
    private val sv = FloatArray(nStelle); private val sf = FloatArray(nStelle); private val sr = FloatArray(nStelle)

    protected var particelle = false
    private val nPart = 46
    private val px = FloatArray(nPart); private val py = FloatArray(nPart)
    private val pv = FloatArray(nPart); private val pr = FloatArray(nPart); private val pph = FloatArray(nPart)
    private val rnd = Random(7)
    private var ultimoFrame = 0L

    init {
        for (i in 0 until nStelle) {
            sx[i] = rnd.nextFloat() * N.W; sy[i] = rnd.nextFloat() * N.HORIZON
            sv[i] = 0.4f + rnd.nextFloat() * 1.6f; sf[i] = rnd.nextFloat() * 6.28f; sr[i] = 0.6f + rnd.nextFloat() * 1.3f
        }
        for (i in 0 until nPart) {
            px[i] = rnd.nextFloat() * N.W; py[i] = 200f + rnd.nextFloat() * (N.H - 200f)
            pv[i] = 10f + rnd.nextFloat() * 26f; pr[i] = 1f + rnd.nextFloat() * 1.8f; pph[i] = rnd.nextFloat() * 6.28f
        }
    }

    protected val esagono = Path().apply {
        for (k in 0 until 6) {
            val a = (PI / 3 * k - PI / 2).toFloat()
            if (k == 0) moveTo(cos(a), sin(a)) else lineTo(cos(a), sin(a))
        }
        close()
    }

    // ---------- formattazione ----------
    protected val fmt2: NumberFormat = NumberFormat.getNumberInstance(Locale.ITALY).apply {
        minimumFractionDigits = 2; maximumFractionDigits = 2
    }
    protected fun pct(x: Double) = (if (x >= 0) "+" else "−") + fmt2.format(abs(x * 100)) + "%"
    protected fun euro(x: Double) = fmt2.format(x) + " €"
    protected fun euroSegno(x: Double) = (if (x >= 0) "+" else "−") + fmt2.format(abs(x)) + " €"
    protected fun dataBreve(iso: String) = if (iso.length >= 10) iso.substring(8, 10) + "/" + iso.substring(5, 7) else iso

    private val fOra = SimpleDateFormat("HH:mm", Locale.ITALY)
    private val fSec = SimpleDateFormat("ss", Locale.ITALY)
    private val fData = SimpleDateFormat("EEEE d MMMM yyyy", Locale.ITALY)
    private var ultimoSecondo = -1L
    protected var strOra = ""; protected var strSec = ""; protected var strData = ""

    protected val avvio = SystemClock.elapsedRealtime()

    protected fun descriviMeteo(c: Int) = when (c) {
        0 -> "SERENO"
        1, 2 -> "POCO NUVOLOSO"
        3 -> "NUVOLOSO"
        45, 48 -> "NEBBIA"
        in 51..57 -> "PIOVIGGINE"
        in 61..67 -> "PIOGGIA"
        in 71..77 -> "NEVE"
        in 80..82 -> "ROVESCI"
        in 85..86 -> "NEVICATE"
        in 95..99 -> "TEMPORALE"
        else -> "—"
    }

    // =====================================================================

    /** Prepara il fotogramma: scala, sfondo e spostamento anti burn-in. Restituisce il tempo in secondi. */
    protected fun iniziaFrame(c: Canvas): Float {
        val now = SystemClock.elapsedRealtime()
        val dt = if (ultimoFrame == 0L) 0f else ((now - ultimoFrame) / 1000f).coerceAtMost(0.1f)
        ultimoFrame = now
        val t = (now - avvio) / 1000f
        aggiornaOrologio()
        c.save()
        c.scale(width / N.W, height / N.H)
        disegnaSfondo(c, t, dt)
        val minuto = System.currentTimeMillis() / 60_000
        c.translate(((minuto * 37) % 11 - 5).toFloat(), ((minuto * 53) % 7 - 3).toFloat())
        return t
    }

    protected fun fineFrame(c: Canvas) {
        // Di notte attenua tutto, per non accecare al buio
        if (buio > 0.01f) {
            pFill.reset(); pFill.color = N.withAlpha(Color.BLACK, (buio * 255).toInt())
            c.drawRect(-20f, -20f, N.W + 20f, N.H + 20f, pFill)
        }
        c.restore()
        postInvalidateDelayed(33) // ~30 fps: fluido ma leggero per il Chromecast HD
    }

    private fun aggiornaOrologio() {
        val ms = System.currentTimeMillis()
        val s = ms / 1000
        if (s == ultimoSecondo) return
        ultimoSecondo = s
        val d = Date(ms)
        strOra = fOra.format(d); strSec = fSec.format(d); strData = fData.format(d).uppercase(Locale.ITALY)
    }

    private fun disegnaSfondo(c: Canvas, t: Float, dt: Float) {
        aggiornaCielo()
        c.drawRect(-10f, -10f, N.W + 10f, N.HORIZON, pCielo)
        c.drawRect(-10f, N.HORIZON, N.W + 10f, N.H + 10f, pSuolo)

        // Alone colorato che segue la selezione, con passaggio graduale
        tinta = N.lerpColor(tinta, tintaTarget, 0.05f)
        if (tinta != tintaFiltro) {
            pTinta.colorFilter = PorterDuffColorFilter(tinta, PorterDuff.Mode.SRC_IN)
            tintaFiltro = tinta
        }
        pTinta.alpha = (70 + 20 * sin(t * 0.5f)).toInt()
        c.drawCircle(640f, 500f, 760f, pTinta)

        nebulose.forEachIndexed { i, (p, pos) ->
            p.alpha = (200 + 55 * sin(t * 0.25f + i * 2f)).toInt()
            c.drawCircle(pos[0], pos[1], pos[2], p)
        }

        // Stelle: brillano di più quando è buio
        pFill.reset(); pFill.isAntiAlias = true
        val visibilitaStelle = 0.2f + 0.8f * (buio / 0.3f).coerceIn(0f, 1f)
        for (i in 0 until nStelle) {
            val a = (0.25f + 0.75f * (0.5f + 0.5f * sin(t * sv[i] + sf[i]))) * visibilitaStelle
            pFill.color = N.withAlpha(if (i % 7 == 0) N.CYAN else N.TEXT, (a * 190).toInt())
            c.drawCircle(sx[i], sy[i], sr[i], pFill)
        }

        if (aurora) disegnaAurora(c, t)
        disegnaSole(c, t)

        // Montagne wireframe sull'orizzonte
        pFill.reset(); pFill.isAntiAlias = true; pFill.color = N.lerpColor(cieloBasso, Color.BLACK, 0.82f)
        c.drawPath(montagne, pFill)
        stroke(c, montagne, coloreGriglia, 1.6f, glow = true, alpha = 230)

        // Griglia in prospettiva che scorre verso di noi
        c.save()
        c.clipRect(0f, N.HORIZON, N.W, N.H)
        pStroke.reset(); pStroke.isAntiAlias = true; pStroke.strokeWidth = 1f
        val griglia = N.lerpColor(coloreGriglia, tinta, 0.25f)
        for (k in -16..16) {
            pStroke.color = N.withAlpha(griglia, 46)
            c.drawLine(N.W / 2 + k * 14f, N.HORIZON, N.W / 2 + k * 175f, N.H + 220f, pStroke)
        }
        val fase = (t * 0.22f) % 1f
        for (k in 0 until 16) {
            val y = N.HORIZON + (N.H - N.HORIZON) * (1.15f / (k + 1 - fase))
            if (y > N.H) continue
            pStroke.color = N.withAlpha(griglia, (((y - N.HORIZON) / (N.H - N.HORIZON)) * 140).toInt())
            c.drawLine(0f, y, N.W, y, pStroke)
        }
        c.restore()
        pStroke.color = N.withAlpha(sole2, 200); pStroke.strokeWidth = 2f
        c.drawLine(0f, N.HORIZON, N.W, N.HORIZON, pStroke)

        if (particelle) {
            for (i in 0 until nPart) {
                py[i] -= pv[i] * dt
                px[i] += sin(t * 0.8f + pph[i]) * 6f * dt
                if (py[i] < 180f) { py[i] = N.H + rnd.nextFloat() * 60f; px[i] = rnd.nextFloat() * N.W }
                val a = ((py[i] - 180f) / (N.H - 180f)).coerceIn(0f, 1f)
                val col = if (i % 3 == 0) N.MAGENTA else if (i % 3 == 1) N.CYAN else tinta
                glowDot(c, px[i], py[i], pr[i], col, a * (0.6f + 0.4f * sin(t * 2f + pph[i])))
            }
        }

        val ys = ((t % 10f) / 10f) * (N.H + 140f) - 140f
        c.save(); c.translate(0f, ys); c.drawRect(0f, 0f, N.W, 140f, pScan); c.restore()
    }

    /** Il sole retrò: sfumato dal giallo al rosa, con strisce orizzontali che scendono lente. */
    private fun disegnaSole(c: Canvas, t: Float) {
        if (soleY - SOLE_R >= N.HORIZON) return // di notte è sotto l'orizzonte
        c.drawCircle(640f, soleY, SOLE_R * 2.3f, pAloneSole)
        c.save()
        c.clipRect(0f, 0f, N.W, N.HORIZON)
        c.clipPath(solePath)
        val top = soleY - SOLE_R
        val inizioStrisce = soleY - SOLE_R * 0.05f
        c.drawRect(440f, top, 840f, inizioStrisce, pSole)
        // Fasce sempre più sottili verso il basso, separate da spazi sempre più larghi
        val passo = SOLE_R * 0.15f
        val scorri = (t * 7f) % passo
        var y = inizioStrisce - passo + scorri
        while (y < soleY + SOLE_R) {
            val prog = ((y - inizioStrisce) / (SOLE_R * 1.05f)).coerceIn(0f, 1f)
            val spazio = 2f + prog * passo * 0.6f
            val fasciaTop = maxOf(y, inizioStrisce)
            if (y + passo - spazio > fasciaTop) c.drawRect(440f, fasciaTop, 840f, y + passo - spazio, pSole)
            y += passo
        }
        c.restore()
    }

    private fun disegnaAurora(c: Canvas, t: Float) {
        for (k in 0..2) {
            auroraPath.reset()
            val base = 175f + k * 75f
            var x = -40f
            while (x <= N.W + 40f) {
                val y = base + 42f * sin(x * 0.0055f + t * (0.30f + k * 0.11f) + k * 2.1f) +
                    16f * sin(x * 0.017f - t * 0.45f + k)
                if (x == -40f) auroraPath.moveTo(x, y) else auroraPath.lineTo(x, y)
                x += 40f
            }
            val respiro = 0.6f + 0.4f * sin(t * 0.7f + k * 1.7f)
            for ((w, a) in arrayOf(110f to 9, 50f to 16, 16f to 34, 2.5f to 110)) {
                pAurora.strokeWidth = w
                pAurora.alpha = (a * respiro).toInt()
                c.drawPath(auroraPath, pAurora)
            }
        }
    }

    // ---------- intestazione ----------
    protected fun disegnaIntestazione(c: Canvas, t: Float, sottotitolo: String, meteo: Meteo?) {
        c.save()
        c.translate(62f, 62f)
        c.save(); c.scale(19f, 19f); stroke(c, esagono, N.CYAN, 2.2f / 19f, glow = true); c.restore()
        c.save(); c.rotate(t * 25f); c.scale(9f, 9f); stroke(c, esagono, N.MAGENTA, 1.8f / 9f, glow = false); c.restore()
        c.restore()

        text(c, "ORBITA", 96f, 70f, 30f, N.TEXT, tfCond, spacing = 0.38f, glow = N.CYAN)
        text(c, sottotitolo, 98f, 92f, 11.5f, N.DIM, tfCond, spacing = 0.25f)

        text(c, strOra, 1200f, 80f, 60f, N.TEXT, tfThin, align = Paint.Align.RIGHT, shader = shOrologio, glow = N.VIOLET)
        text(c, strSec, 1206f, 80f, 20f, N.MAGENTA, tfMono)
        text(c, strData, 1240f, 102f, 11.5f, N.DIM, tfCond, align = Paint.Align.RIGHT, spacing = 0.22f)

        if (meteo != null) {
            val tx = 985f
            text(c, "${meteo.temp}°", tx, 76f, 44f, N.TEXT, tfLight, align = Paint.Align.RIGHT)
            pText.textSize = 44f; pText.typeface = tfLight; pText.letterSpacing = 0f
            val lx = tx - pText.measureText("${meteo.temp}°") - 14f
            text(c, meteo.luogo, lx, 50f, 11.5f, N.DIM, tfCond, align = Paint.Align.RIGHT, spacing = 0.22f)
            text(c, descriviMeteo(meteo.codice), lx, 67f, 12.5f, N.CYAN, tfCond, align = Paint.Align.RIGHT, spacing = 0.15f)
            text(c, "${meteo.min}° / ${meteo.max}°", lx, 84f, 11.5f, N.DIM, tfMono, align = Paint.Align.RIGHT)
            pStroke.reset(); pStroke.isAntiAlias = true; pStroke.strokeWidth = 1f; pStroke.color = N.withAlpha(N.VIOLET, 120)
            c.drawLine(1012f, 40f, 1012f, 98f, pStroke)
        }

        c.drawLine(40f, 118f, 1240f, 118f, pSeparatore)
        glowDot(c, 40f + (t * 140f) % 1200f, 118f, 2.5f, N.CYAN, 0.8f)
    }

    // =====================================================================
    // PRIMITIVE
    // =====================================================================

    protected fun pannello(c: Canvas, l: Float, t: Float, r: Float, b: Float, titolo: String?) {
        pFill.reset(); pFill.isAntiAlias = true; pFill.color = N.PANEL
        c.drawRoundRect(l, t, r, b, 14f, 14f, pFill)
        pBordo.alpha = 120
        c.drawRoundRect(l, t, r, b, 14f, 14f, pBordo)
        pStroke.reset(); pStroke.isAntiAlias = true; pStroke.strokeWidth = 2f; pStroke.color = N.CYAN
        c.drawLine(l - 4f, t - 4f, l + 18f, t - 4f, pStroke)
        c.drawLine(l - 4f, t - 4f, l - 4f, t + 18f, pStroke)
        pStroke.color = N.MAGENTA
        c.drawLine(r + 4f, b + 4f, r - 18f, b + 4f, pStroke)
        c.drawLine(r + 4f, b + 4f, r + 4f, b - 18f, pStroke)
        if (titolo != null) {
            pFill.color = N.CYAN
            c.drawRect(l + 24f, t + 22f, l + 30f, t + 28f, pFill)
            text(c, titolo, l + 38f, t + 29f, 11f, N.DIM, tfCond, spacing = 0.22f)
        }
    }

    protected fun text(
        c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, tf: Typeface,
        align: Paint.Align = Paint.Align.LEFT, spacing: Float = 0f, glow: Int = 0, shader: Shader? = null,
    ) {
        pText.typeface = tf
        pText.textSize = size
        pText.color = color
        pText.textAlign = align
        pText.letterSpacing = spacing
        pText.shader = shader
        if (glow != 0) pText.setShadowLayer(size * 0.35f, 0f, 0f, N.withAlpha(glow, 200)) else pText.clearShadowLayer()
        c.drawText(s, x, y, pText)
        pText.shader = null
        pText.clearShadowLayer()
    }

    protected fun misura(s: String, size: Float, tf: Typeface, spacing: Float = 0f): Float {
        pText.typeface = tf; pText.textSize = size; pText.letterSpacing = spacing
        return pText.measureText(s)
    }

    /** Spezza un testo in righe che stanno in [maxW]; l'ultima riga finisce con "…" se il testo è troppo lungo. */
    protected fun aCapo(s: String, size: Float, tf: Typeface, maxW: Float, maxRighe: Int, spacing: Float = 0f): List<String> {
        val parole = s.split(" ").filter { it.isNotEmpty() }
        val righe = mutableListOf<String>()
        var corrente = ""
        var i = 0
        while (i < parole.size) {
            val prova = if (corrente.isEmpty()) parole[i] else "$corrente ${parole[i]}"
            if (misura(prova, size, tf, spacing) <= maxW || corrente.isEmpty()) { corrente = prova; i++ }
            else {
                righe += corrente; corrente = ""
                if (righe.size == maxRighe) break
            }
        }
        if (righe.size < maxRighe && corrente.isNotEmpty()) { righe += corrente; corrente = "" }
        if (i < parole.size || corrente.isNotEmpty()) {
            var ultima = righe.last()
            while (ultima.isNotEmpty() && misura("$ultima…", size, tf, spacing) > maxW) ultima = ultima.dropLast(1)
            righe[righe.size - 1] = ultima.trimEnd() + "…"
        }
        return righe
    }

    /** Linea "al neon": passate sovrapposte, dalla più larga e trasparente alla più sottile. */
    protected fun stroke(c: Canvas, p: Path, color: Int, width: Float, glow: Boolean, alpha: Int = 255) {
        pStroke.reset(); pStroke.isAntiAlias = true; pStroke.style = Paint.Style.STROKE
        pStroke.strokeCap = Paint.Cap.ROUND; pStroke.strokeJoin = Paint.Join.ROUND
        if (glow) {
            pStroke.color = N.withAlpha(color, 28); pStroke.strokeWidth = width * 4.5f; c.drawPath(p, pStroke)
            pStroke.color = N.withAlpha(color, 60); pStroke.strokeWidth = width * 2.4f; c.drawPath(p, pStroke)
        }
        pStroke.color = N.withAlpha(color, alpha); pStroke.strokeWidth = width
        c.drawPath(p, pStroke)
    }

    protected fun glowDot(c: Canvas, x: Float, y: Float, r: Float, color: Int, intensita: Float) {
        pFill.reset(); pFill.isAntiAlias = true
        pFill.color = N.withAlpha(color, (40 * intensita).toInt()); c.drawCircle(x, y, r * 3.2f, pFill)
        pFill.color = N.withAlpha(color, (90 * intensita).toInt()); c.drawCircle(x, y, r * 1.8f, pFill)
        pFill.color = N.withAlpha(color, (255 * intensita).toInt()); c.drawCircle(x, y, r, pFill)
        pFill.color = N.withAlpha(N.TEXT, (230 * intensita).toInt()); c.drawCircle(x, y, r * 0.45f, pFill)
    }

    /** Anello percentuale con alone. */
    protected fun anello(c: Canvas, cx: Float, cy: Float, r: Float, frac: Float, color: Int, spessore: Float = 7f) {
        pStroke.reset(); pStroke.isAntiAlias = true; pStroke.style = Paint.Style.STROKE
        pStroke.strokeWidth = spessore; pStroke.color = N.withAlpha(N.DIM, 50)
        c.drawCircle(cx, cy, r, pStroke)
        val sweep = 360f * frac.coerceIn(0f, 1f)
        pStroke.strokeCap = Paint.Cap.ROUND
        pStroke.color = N.withAlpha(color, 50); pStroke.strokeWidth = spessore * 2.2f
        c.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, sweep, false, pStroke)
        pStroke.color = color; pStroke.strokeWidth = spessore
        c.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, sweep, false, pStroke)
    }

    // ---------- icone meteo disegnate e animate ----------
    protected fun iconaMeteo(c: Canvas, codice: Int, cx: Float, cy: Float, s: Float, t: Float) {
        when (codice) {
            0 -> sole(c, cx, cy, s * 0.32f, t)
            1, 2 -> { sole(c, cx - s * 0.18f, cy - s * 0.16f, s * 0.24f, t); nuvola(c, cx + s * 0.08f, cy + s * 0.1f, s * 0.8f) }
            3 -> nuvola(c, cx, cy, s)
            45, 48 -> {
                pStroke.reset(); pStroke.isAntiAlias = true; pStroke.strokeCap = Paint.Cap.ROUND; pStroke.strokeWidth = s * 0.07f
                for (k in 0..2) {
                    val dx = sin(t * 0.8f + k) * s * 0.08f
                    pStroke.color = N.withAlpha(N.TEXT, 170 - k * 30)
                    c.drawLine(cx - s * 0.45f + dx, cy - s * 0.15f + k * s * 0.2f, cx + s * 0.45f + dx, cy - s * 0.15f + k * s * 0.2f, pStroke)
                }
            }
            in 71..77, 85, 86 -> {
                nuvola(c, cx, cy - s * 0.12f, s)
                for (k in 0..2) {
                    val off = ((t * s * 0.35f + k * s * 0.22f) % (s * 0.55f))
                    glowDot(c, cx - s * 0.25f + k * s * 0.25f, cy + s * 0.15f + off, s * 0.04f, N.TEXT, 1f - off / (s * 0.55f))
                }
            }
            in 95..99 -> {
                nuvola(c, cx, cy - s * 0.12f, s)
                val lampo = if ((t % 2.4f) < 0.18f) 1f else 0.45f
                val p = Path().apply {
                    moveTo(cx + s * 0.05f, cy + s * 0.05f); lineTo(cx - s * 0.1f, cy + s * 0.3f)
                    lineTo(cx + s * 0.04f, cy + s * 0.3f); lineTo(cx - s * 0.08f, cy + s * 0.55f)
                }
                stroke(c, p, N.AMBER, s * 0.05f, glow = true, alpha = (255 * lampo).toInt())
            }
            else -> if (codice in 51..67 || codice in 80..82) {
                nuvola(c, cx, cy - s * 0.12f, s)
                pStroke.reset(); pStroke.isAntiAlias = true; pStroke.strokeCap = Paint.Cap.ROUND; pStroke.strokeWidth = s * 0.045f
                for (k in 0..2) {
                    val off = ((t * s * 0.9f + k * s * 0.2f) % (s * 0.5f))
                    pStroke.color = N.withAlpha(N.CYAN, (255 * (1f - off / (s * 0.5f))).toInt())
                    val x = cx - s * 0.22f + k * s * 0.22f
                    c.drawLine(x, cy + s * 0.15f + off, x - s * 0.05f, cy + s * 0.27f + off, pStroke)
                }
            } else nuvola(c, cx, cy, s)
        }
    }

    private fun sole(c: Canvas, cx: Float, cy: Float, r: Float, t: Float) {
        pStroke.reset(); pStroke.isAntiAlias = true; pStroke.strokeCap = Paint.Cap.ROUND
        c.save(); c.rotate(t * 18f, cx, cy)
        for (k in 0 until 8) {
            val a = (PI / 4 * k).toFloat()
            pStroke.strokeWidth = r * 0.16f; pStroke.color = N.withAlpha(N.AMBER, 200)
            c.drawLine(cx + cos(a) * r * 1.35f, cy + sin(a) * r * 1.35f, cx + cos(a) * r * 1.75f, cy + sin(a) * r * 1.75f, pStroke)
        }
        c.restore()
        // Alone contenuto: quello di glowDot sarebbe troppo grande per un sole così
        pFill.reset(); pFill.isAntiAlias = true
        pFill.color = N.withAlpha(N.AMBER, 45); c.drawCircle(cx, cy, r * 1.25f, pFill)
        pFill.color = N.AMBER; c.drawCircle(cx, cy, r, pFill)
        pFill.color = N.withAlpha(0xFFFFF3C4.toInt(), 200); c.drawCircle(cx - r * 0.2f, cy - r * 0.2f, r * 0.45f, pFill)
    }

    private fun nuvola(c: Canvas, cx: Float, cy: Float, s: Float) {
        pFill.reset(); pFill.isAntiAlias = true
        for ((col, extra) in arrayOf(N.withAlpha(N.CYAN, 40) to s * 0.06f, N.withAlpha(N.TEXT, 235) to 0f)) {
            pFill.color = col
            c.drawCircle(cx - s * 0.22f, cy + s * 0.04f, s * 0.2f + extra, pFill)
            c.drawCircle(cx + s * 0.02f, cy - s * 0.1f, s * 0.27f + extra, pFill)
            c.drawCircle(cx + s * 0.26f, cy + s * 0.05f, s * 0.19f + extra, pFill)
            c.drawRoundRect(cx - s * 0.42f - extra, cy + s * 0.02f - extra, cx + s * 0.45f + extra, cy + s * 0.24f + extra,
                s * 0.12f, s * 0.12f, pFill)
        }
    }

    protected fun rettangolo(l: Float, t: Float, r: Float, b: Float) = RectF(l, t, r, b)
}
