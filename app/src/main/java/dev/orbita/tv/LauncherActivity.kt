package dev.orbita.tv

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import java.util.concurrent.Executors

/** La home di ORBITA. Può sostituire quella di Google TV (vedi README). */
class LauncherActivity : Activity() {
    private lateinit var view: LauncherView
    private lateinit var notizie: NotizieClient
    private lateinit var meteo: MeteoClient
    private lateinit var calcio: CalcioClient
    private lateinit var terra: TerraClient
    private lateinit var fanta: FantaClient
    private lateinit var portafoglio: PortafoglioClient
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private var appDaRicaricare = true

    private val pacchetti = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { appDaRicaricare = true; caricaApp() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = LauncherView(this, ::apri)
        setContentView(view)
        view.setSistema(scorciatoie())
        notizie = NotizieClient(view::setNotizie)
        meteo = MeteoClient(view::setMeteo)
        calcio = CalcioClient(view::setPartite, view::setClassifica)
        terra = TerraClient(view::setTerra)
        fanta = FantaClient(::rosa, view::setFanta)
        portafoglio = PortafoglioClient(this, view::setPortafoglio)
        view.setCalcioIntent(packageManager.getLeanbackLaunchIntentForPackage("com.dazn"))
        oraDiProva(intent)
        registerReceiver(pacchetti, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addDataScheme("package")
        })
    }

    override fun onDestroy() {
        unregisterReceiver(pacchetti)
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        notizie.start(); meteo.start(); calcio.start(); terra.start(); fanta.start(); portafoglio.start()
        if (appDaRicaricare) caricaApp()
        view.invalidate()
    }

    override fun onStop() {
        notizie.stop(); meteo.stop(); calcio.stop(); terra.stop(); fanta.stop(); portafoglio.stop()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) setIntent(intent) // da qui in poi "Indietro" non ci chiude
        if (intent.hasCategory(Intent.CATEGORY_HOME)) view.home()
        oraDiProva(intent)
    }

    /** Per le prove: adb shell am start -n dev.orbita.tv/.LauncherActivity --ef ora 18.5  (−1 = ora reale) */
    private fun oraDiProva(i: Intent?) {
        if (i?.hasExtra("ora") == true) N.oraTest = i.getFloatExtra("ora", -1f)
        // La rosa del fantacalcio: adb shell am start -n dev.orbita.tv/.LauncherActivity --es rosa "Lautaro,Barella,Dimarco/Inter"
        i?.getStringExtra("rosa")?.let {
            getSharedPreferences("fanta", MODE_PRIVATE).edit().putString("rosa", it).apply()
            if (::fanta.isInitialized) fanta.aggiornaOra()
        }
    }

    private fun rosa(): List<String> =
        getSharedPreferences("fanta", MODE_PRIVATE).getString("rosa", "")!!.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (view.tasto(keyCode)) return true
        // Se siamo la home, "Indietro" non deve chiudere niente
        if (keyCode == KeyEvent.KEYCODE_BACK && intent?.hasCategory(Intent.CATEGORY_HOME) == true) return true
        return super.onKeyDown(keyCode, event)
    }

    private fun apri(i: Intent) {
        // Se scegli apposta la home di Google, il servizio non ti riporta subito su ORBITA
        if (i.component?.packageName == HomeService.GOOGLE_HOME) HomeService.permettiGoogle()
        try {
            startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(this, "Impossibile aprire: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun scorciatoie(): List<Voce> {
        val lista = mutableListOf(
            Voce("IMPOSTAZIONI", Intent(Settings.ACTION_SETTINGS), N.MAGENTA, icona = LauncherView.ICONA_IMPOSTAZIONI),
            Voce("WI-FI", Intent(Settings.ACTION_WIFI_SETTINGS), N.VIOLET, icona = LauncherView.ICONA_WIFI),
        )
        // Uscita di sicurezza: la home originale di Google TV, se è ancora attiva
        val google = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .setComponent(ComponentName("com.google.android.apps.tv.launcherx", "com.google.android.apps.tv.launcherx.home.HomeActivity"))
        if (packageManager.resolveActivity(google, 0) != null) {
            lista += Voce("GOOGLE TV", google, N.AMBER, icona = LauncherView.ICONA_GRIGLIA)
        }
        return lista
    }

    private fun caricaApp() {
        appDaRicaricare = false
        io.execute {
            val pm = packageManager
            val trovate = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
                .filter { it.activityInfo.packageName != packageName }
                .distinctBy { it.activityInfo.packageName }
            val voci = trovate.map { voceApp(it) }.sortedBy { it.etichetta.lowercase() }
            ui.post { view.setApp(voci) }
        }
    }

    private fun voceApp(ri: ResolveInfo): Voce {
        val pm = packageManager
        val ai = ri.activityInfo
        val nome = ri.loadLabel(pm).toString()
        val banner: Drawable? = ai.loadBanner(pm) ?: ai.applicationInfo.loadBanner(pm)
        val bmp = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        if (banner != null) {
            banner.setBounds(0, 0, 320, 180); banner.draw(c)
        } else {
            // App senza banner TV: icona su sfondo scuro, il nome lo scrive la home
            val icona = ri.loadIcon(pm)
            val col = coloreMedio(icona)
            c.drawPaint(Paint().apply {
                shader = LinearGradient(0f, 0f, 320f, 180f, N.lerpColor(col, Color.BLACK, 0.55f), N.lerpColor(col, Color.BLACK, 0.85f), Shader.TileMode.CLAMP)
            })
            icona.setBounds(124, 30, 196, 102); icona.draw(c)
        }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            .setClassName(ai.packageName, ai.name)
            .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return Voce(nome, intent, vivace(coloreMedioBitmap(bmp)), bmp, haBanner = banner != null)
    }

    private fun coloreMedio(d: Drawable): Int {
        val b = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, 24, 24); d.draw(Canvas(b))
        return coloreMedioBitmap(b)
    }

    /** Colore medio dei pixel, pesato per la saturazione: il colore "di marca" dell'app. */
    private fun coloreMedioBitmap(b: Bitmap): Int {
        val s = Bitmap.createScaledBitmap(b, 16, 9, true)
        var r = 0.0; var g = 0.0; var bl = 0.0; var peso = 0.0
        val hsv = FloatArray(3)
        for (x in 0 until s.width) for (y in 0 until s.height) {
            val p = s.getPixel(x, y)
            if (Color.alpha(p) < 128) continue
            Color.colorToHSV(p, hsv)
            val w = 0.05 + hsv[1] * hsv[2]
            r += Color.red(p) * w; g += Color.green(p) * w; bl += Color.blue(p) * w; peso += w
        }
        if (peso == 0.0) return N.VIOLET
        return Color.rgb((r / peso).toInt(), (g / peso).toInt(), (bl / peso).toInt())
    }

    private fun vivace(col: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(col, hsv)
        if (hsv[1] < 0.12f) return N.VIOLET // app in bianco e nero: usa il viola di ORBITA
        hsv[1] = hsv[1].coerceAtLeast(0.6f)
        hsv[2] = hsv[2].coerceAtLeast(0.92f)
        return Color.HSVToColor(hsv)
    }
}
