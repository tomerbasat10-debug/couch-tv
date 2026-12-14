package app.couchtv.launcher.home

import android.content.ComponentCallbacks2

/**
 * What the native home gives back when Android asks (MainActivity.onTrimMemory, issue #11). On a 2 GB box the
 * low-memory killer weighs what couch-tv holds while yes+ or another app is in front; the aerial player is already
 * released on pause (BackgroundView.pause), the picture caches were not.
 *
 * - The home is hidden (UI_HIDDEN): the newest quarter of the posters stays, so Keep watching is there at once on the
 *   return; the Dock icons stay too (small, and the Dock is the first thing seen).
 * - couch-tv is a kill candidate (BACKGROUND and above): every poster and every icon in memory goes. Icons come back
 *   from HomeCache on disk, posters from where they came from. Bitmaps still shown by a view are not freed by this.
 * - While the home is in front (the RUNNING_* levels) nothing is dropped.
 */
internal object HomeMemory {
    /** Bumped on every trim so in-flight Poster/DockIcon loads do not put bitmaps back into a cleared cache. */
    @Volatile var generation: Int = 0
        private set

    fun trim(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
                generation++
                Posters.trimTo(0)
                DockIcons.clear()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                generation++
                Posters.trimTo(Posters.BUDGET / 4)
            }
        }
    }

    internal fun resetForTest() { generation = 0 }
}
