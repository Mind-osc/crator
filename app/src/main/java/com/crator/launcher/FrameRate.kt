package com.crator.launcher

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.WindowManager

/**
 * 120Hz ΜΟΝΟ όσο κινείται κάτι (άγγιγμα, σελίδες, συρτάρι, σύρσιμο).
 * Ζητάμε από το παράθυρο τον γρηγορότερο ρυθμό της οθόνης και τον αφήνουμε ~0,7″ μετά την τελευταία κίνηση,
 * ώστε όταν η οθόνη είναι ακίνητη να πέφτει χαμηλά (μπαταρία) όπως ορίζει το σύστημα.
 */
object FrameRate {
    private const val HOLD_MS = 700L
    private var activity: Activity? = null
    private var fastMode = 0
    private var boosted = false
    private val main = Handler(Looper.getMainLooper())
    private val release = Runnable { set(false) }

    fun bind(a: Activity) {
        activity = a
        fastMode = runCatching {
            val d = a.display ?: return@runCatching 0
            val cur = d.mode
            d.supportedModes
                .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                .maxByOrNull { it.refreshRate }
                ?.takeIf { it.refreshRate > 61f }?.modeId ?: 0
        }.getOrDefault(0)
    }

    fun unbind(a: Activity) {
        if (activity !== a) return
        main.removeCallbacks(release)
        set(false)
        activity = null
    }

    /** Καλείται σε κάθε κίνηση: κρατά τα 120Hz για λίγο ακόμα */
    fun boost() {
        if (fastMode == 0 || activity == null) return
        if (!boosted) set(true)
        main.removeCallbacks(release)
        main.postDelayed(release, HOLD_MS)
    }

    private fun set(on: Boolean) {
        if (boosted == on) return
        val a = activity ?: return
        boosted = on
        runCatching {
            val w = a.window
            val lp: WindowManager.LayoutParams = w.attributes
            lp.preferredDisplayModeId = if (on) fastMode else 0
            w.attributes = lp
        }
    }
}
