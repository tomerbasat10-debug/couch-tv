package app.couchtv.launcher.home

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What the native home draws first on a cold start: JSON snapshots (apps, Watch Next) and Dock icons, kept on
 * disk under [dir] (cacheDir/home; icons in dir/icons). Every read tolerates a missing or corrupt file (null).
 */
class HomeCache(private val dir: File) {
    private val icons get() = File(dir, "icons")

    private fun safe(name: String) = name.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun write(f: File, bytes: ByteArray) {
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    fun put(name: String, json: String) = write(File(dir, safe(name) + ".json"), json.toByteArray())

    /** The saved JSON text, or null when missing or not valid JSON. */
    fun get(name: String): String? = runCatching {
        val text = File(dir, safe(name) + ".json").readText()
        if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text)
        text
    }.getOrNull()

    /** The saved icon, or null when missing or not a PNG. */
    fun icon(pkg: String): Bitmap? = runCatching {
        val f = File(icons, safe(pkg) + ".png")
        val head = ByteArray(4)
        val ok = f.inputStream().use { it.read(head) == 4 } && head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte()
        if (ok) BitmapFactory.decodeFile(f.path) else null
    }.getOrNull()

    /** Saved as a PNG, scaled once down to the Dock tile size (never up). */
    fun putIcon(pkg: String, b: Bitmap) {
        runCatching {
            val m = maxOf(b.width, b.height)
            val s = if (m > ICON_PX) Bitmap.createScaledBitmap(b, maxOf(1, b.width * ICON_PX / m), maxOf(1, b.height * ICON_PX / m), true) else b
            val out = java.io.ByteArrayOutputStream()
            s.compress(Bitmap.CompressFormat.PNG, 100, out)
            write(File(icons, safe(pkg) + ".png"), out.toByteArray())
        }
    }

    companion object { /** Night Dock tile 7rem = 112 px at 1080p, shown up to 1.16x on focus = 130 px: the next multiple of 4. */
        const val ICON_PX = 132
    }
}
