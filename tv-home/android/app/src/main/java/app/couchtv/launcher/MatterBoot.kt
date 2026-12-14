package app.couchtv.launcher

import android.content.Context
import java.io.File

/**
 * Matter starts only when it is needed. At app start it starts only if Matter devices were added before (their live
 * state should run, as upstream does); otherwise it waits for the first ask from the smart home page (MatterPage).
 * On a 2 GB box with no Matter devices this keeps the resolver, the store and the controller out of every start.
 */
internal object MatterBoot {
    @Volatile var started = false
        private set

    /** App.onCreate: the store's devices file is there only once a device was added. */
    fun atStart(c: Context) {
        if (File(c.filesDir, "matter/nodes.json").isFile) ensure(c)
    }

    /** Installs the resolver (before the first Matter call) and loads the saved devices, once on success. */
    @Synchronized fun ensure(c: Context) {
        if (started) return
        val ok = runCatching {
            dev.couchtv.ontv.matter.DiscoveryChipResolver.install(c)
            dev.couchtv.ontv.matter.Matter.init(c)
        }.isSuccess
        // Only latch after init succeeds so a failed first try can be retried later.
        if (ok) started = true
    }

    internal fun resetForTest() { started = false }
}
