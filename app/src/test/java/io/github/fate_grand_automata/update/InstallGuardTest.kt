package io.github.fate_grand_automata.update

import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InstallGuardTest {
    @BeforeTest fun reset() = InstallGuard.resetForTest()

    @AfterTest fun clean() = InstallGuard.resetForTest()

    @Test fun `a script start is refused once an install is committed`() {
        assertTrue(InstallGuard.beginInstall { true })
        assertFalse(InstallGuard.beginScriptStart())
        assertFalse(InstallGuard.scriptBusy.value)
    }

    @Test fun `a script start is allowed again after a failed install ended`() {
        assertTrue(InstallGuard.beginInstall { true })
        InstallGuard.installEnded()
        assertTrue(InstallGuard.beginScriptStart())
    }

    @Test fun `an install is refused while a script is starting or running`() {
        assertTrue(InstallGuard.beginScriptStart())
        assertFalse(InstallGuard.beginInstall { true })
        InstallGuard.setScriptBusy { false }
        assertTrue(InstallGuard.beginInstall { true })
    }

    @Test fun `the script busy value is worked out inside the guard so a start cannot slip in between`() {
        lateinit var start: Thread
        InstallGuard.setScriptBusy {
            start = thread { InstallGuard.beginScriptStart() }
            start.join(200)
            assertTrue(start.isAlive)
            false
        }
        start.join()
        assertTrue(InstallGuard.scriptBusy.value)
        assertFalse(InstallGuard.beginInstall { true })
    }

    @Test fun `after a process start the game counts as played until FGA's own screen starts`() {
        ForegroundGame.resetForTest()
        assertTrue(ForegroundGame.lastWindowIsFgo)
        ForegroundGame.onOwnActivityStarted()
        assertFalse(ForegroundGame.lastWindowIsFgo)
        ForegroundGame.onWindowStateChanged(true)
        assertTrue(ForegroundGame.lastWindowIsFgo)
    }

    @Test fun `started FGA screens are counted across screens and rotations`() {
        val screens = StartedActivities()
        assertFalse(screens.any)
        screens.onStarted()
        screens.onStarted()
        screens.onStopped(changingConfigurations = false)
        assertTrue(screens.any)
        screens.onStopped(changingConfigurations = true)
        assertTrue(screens.any)
        screens.onStarted()
        assertTrue(screens.any)
        screens.onStopped(changingConfigurations = false)
        assertFalse(screens.any)
        screens.onStopped(changingConfigurations = false)
        assertFalse(screens.any)
        screens.onStarted()
        assertTrue(screens.any)
    }

    @Test fun `an install is refused when the gate is closed`() {
        assertFalse(InstallGuard.beginInstall { false })
        assertFalse(InstallGuard.committed.value)
    }
}
