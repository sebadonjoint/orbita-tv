package dev.orbita.tv

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent

/**
 * Rende ORBITA la home senza toccare il sistema: quando compare la home di Google TV
 * (tasto Home, accensione, uscita da un'app...) la sostituisce subito con ORBITA.
 *
 * Riceve eventi SOLO dalla home di Google (vedi res/xml/accessibility_home.xml),
 * non legge tasti né il contenuto delle finestre.
 * Si spegne da Impostazioni → Sistema → Accessibilità → ORBITA come home.
 */
class HomeService : AccessibilityService() {

    companion object {
        const val GOOGLE_HOME = "com.google.android.apps.tv.launcherx"
        private const val PAUSA_MS = 5 * 60_000L

        /** Fino a quando lasciare in pace la home di Google, se l'hai scelta apposta da ORBITA. */
        @Volatile private var googleFino = 0L

        fun permettiGoogle() { googleFino = SystemClock.elapsedRealtime() + PAUSA_MS }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (event.packageName != GOOGLE_HOME) return
        if (SystemClock.elapsedRealtime() < googleFino) return
        startActivity(
            Intent(this, LauncherActivity::class.java)
                .addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
        )
    }

    override fun onInterrupt() {}
}
