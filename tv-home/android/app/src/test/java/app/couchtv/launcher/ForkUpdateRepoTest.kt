package app.couchtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Tomer's fork: any build without -PupdateRepo (a debug or benchmark build from this repository) looks for updates in
 * the fork's releases. Seagey/couch-tv's releases are signed with another key, so Android could never install them
 * over this app. scripts/fork_release.py also passes the fork explicitly.
 */
class ForkUpdateRepoTest {
    @Test fun buildsLookForUpdatesInTheFork() {
        assertEquals("tomerbasat10-debug/couch-tv", BuildConfig.UPDATE_REPO)
    }
}
