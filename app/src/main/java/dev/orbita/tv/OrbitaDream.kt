package dev.orbita.tv

import android.service.dreams.DreamService

/** Il salvaschermo synthwave di ORBITA. */
class OrbitaDream : DreamService() {
    private var meteo: MeteoClient? = null
    private var notizie: NotizieClient? = null
    private var calcio: CalcioClient? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false // qualsiasi tasto chiude il salvaschermo
        isFullscreen = true
        isScreenBright = true
        val view = AmbientView(this)
        setContentView(view)
        meteo = MeteoClient(view::setMeteo)
        notizie = NotizieClient(view::setNotizie)
        calcio = CalcioClient(view::setPartite)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        meteo?.start(); notizie?.start(); calcio?.start()
    }

    override fun onDreamingStopped() {
        meteo?.stop(); notizie?.stop(); calcio?.stop()
        super.onDreamingStopped()
    }
}
