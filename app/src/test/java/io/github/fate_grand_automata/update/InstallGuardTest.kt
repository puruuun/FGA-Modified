package io.github.fate_grand_automata.update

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
        InstallGuard.setScriptBusy(false)
        assertTrue(InstallGuard.beginInstall { true })
    }

    @Test fun `an install is refused when the gate is closed`() {
        assertFalse(InstallGuard.beginInstall { false })
        assertFalse(InstallGuard.committed.value)
    }
}
