package io.github.fate_grand_automata.update

import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InstallGuardTest {
    @BeforeTest fun reset() = InstallGuard.resetForTest()

    @AfterTest fun clean() {
        InstallGuard.resetForTest()
        ForegroundGame.resetForTest()
    }

    @Test fun `a script start is refused once an install is committed`() {
        assertTrue(InstallGuard.beginInstall { true })
        assertNull(InstallGuard.beginScriptStart())
        assertFalse(InstallGuard.scriptBusy.value)
    }

    @Test fun `a script start is allowed again after a failed install ended`() {
        assertTrue(InstallGuard.beginInstall { true })
        InstallGuard.installEnded()
        assertNotNull(InstallGuard.beginScriptStart())
    }

    @Test fun `an install is refused while a script is starting or running`() {
        val start = assertNotNull(InstallGuard.beginScriptStart())
        assertFalse(InstallGuard.beginInstall { true })
        start.release()
        assertTrue(InstallGuard.beginInstall { true })
    }

    @Test fun `the script stays busy until every holder has let go and a second release changes nothing`() {
        val start = assertNotNull(InstallGuard.beginScriptStart())
        val thread = InstallGuard.holdScript()
        start.release()
        assertTrue(InstallGuard.scriptBusy.value)
        start.release()
        assertTrue(InstallGuard.scriptBusy.value)
        assertFalse(InstallGuard.beginInstall { true })
        thread.release()
        assertFalse(InstallGuard.scriptBusy.value)
        assertTrue(InstallGuard.beginInstall { true })
    }

    @Test fun `a start racing an install either holds the script or is refused`() {
        repeat(200) {
            InstallGuard.resetForTest()
            var hold: InstallGuard.ScriptHold? = null
            val start = thread { hold = InstallGuard.beginScriptStart() }
            val installed = InstallGuard.beginInstall { true }
            start.join()
            assertTrue(installed != (hold != null))
        }
    }

    @Test fun `after a process start the game counts as played until FGA's own screen starts`() {
        ForegroundGame.resetForTest()
        assertTrue(ForegroundGame.lastWindowIsFgo)
        ForegroundGame.onOwnActivityStarted()
        assertFalse(ForegroundGame.lastWindowIsFgo)
        ForegroundGame.onWindowStateChanged(FGO_PACKAGE, OWN_PACKAGE, true)
        assertTrue(ForegroundGame.lastWindowIsFgo)
    }

    @Test fun `windows of System UI and FGA itself leave the game flag alone and other apps clear it`() {
        ForegroundGame.onWindowStateChanged(FGO_PACKAGE, OWN_PACKAGE, true)
        ForegroundGame.onWindowStateChanged("com.android.systemui", OWN_PACKAGE, false)
        assertTrue(ForegroundGame.lastWindowIsFgo)
        ForegroundGame.onWindowStateChanged(OWN_PACKAGE, OWN_PACKAGE, false)
        assertTrue(ForegroundGame.lastWindowIsFgo)
        ForegroundGame.onWindowStateChanged("com.example.launcher", OWN_PACKAGE, false)
        assertFalse(ForegroundGame.lastWindowIsFgo)
    }

    @Test fun `open FGA screens are counted across screens and rotations`() {
        val screens = ActivityCount()
        assertFalse(screens.any)
        screens.opened()
        screens.opened()
        screens.closed(changingConfigurations = false)
        assertTrue(screens.any)
        screens.closed(changingConfigurations = true)
        assertTrue(screens.any)
        screens.opened()
        assertTrue(screens.any)
        screens.closed(changingConfigurations = false)
        assertFalse(screens.any)
        screens.closed(changingConfigurations = false)
        assertFalse(screens.any)
        screens.opened()
        assertTrue(screens.any)
    }

    @Test fun `an install is refused when the gate is closed`() {
        assertFalse(InstallGuard.beginInstall { false })
        assertFalse(InstallGuard.committed.value)
    }
}
