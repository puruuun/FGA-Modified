package io.github.fate_grand_automata.scripts

import io.github.lib_automata.Location
import io.github.lib_automata.Pattern
import io.github.lib_automata.PlatformImpl
import io.github.lib_automata.RealScale
import io.github.lib_automata.ResizedScreenshotProvider
import io.github.lib_automata.ScreenshotManager
import io.github.lib_automata.ScreenshotService
import io.github.lib_automata.Size
import io.github.lib_automata.StandardAutomataApi
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame

class FreshSnapshotTest {
    @Test
    fun cachedImageCannotServeAsASecondObservation() {
        val area = FgoGameAreaManager(Size(1280, 720)) { Location() }
        val source = mockk<ScreenshotService>()
        val original = mockk<Pattern>(relaxed = true)
        val retry = mockk<Pattern>(relaxed = true)
        val firstCrop = mockk<Pattern>(relaxed = true)
        val lastCrop = mockk<Pattern>(relaxed = true)
        every { source.takeScreenshot() } returns original
        every { source.takeFreshScreenshot() } returnsMany listOf(null, retry)
        every { original.crop(area.gameArea) } returns firstCrop
        every { retry.crop(area.gameArea) } returns lastCrop
        ScreenshotManager(area, source, RealScale(area)).use { manager ->
            val automation = StandardAutomataApi(manager, mockk(), mockk(), mockk(), mockk(), mockk(), mockk())
            val api = FgoAutomataApi(automation, mockk(), mockk(), mockk(), mockk())
            val first = api.useSameSnapIn { manager.getScreenshot() }
            assertSame(firstCrop, first)
            assertNull(api.useFreshSnapIn<Pattern> { error("no new image") })
            assertFalse(manager.usePreviousSnap)
            val failure = assertFailsWith<IllegalStateException> {
                api.useFreshSnapIn<Unit> {
                    assertSame(lastCrop, manager.getScreenshot())
                    assertSame(lastCrop, manager.getScreenshot())
                    error("marker read interrupted")
                }
            }
            assertEquals("marker read interrupted", failure.message)
            assertFalse(manager.usePreviousSnap)
        }
        verify(exactly = 1) { source.takeScreenshot() }
        verify(exactly = 2) { source.takeFreshScreenshot() }
        verify(exactly = 1) { firstCrop.close() }
        verify(exactly = 1) { lastCrop.close() }
        verify(exactly = 0) { original.close() }
        verify(exactly = 0) { retry.close() }
    }

    @Test
    fun resizerReturnsOnlyACurrentFrame() {
        val source = mockk<ScreenshotService>(relaxed = true)
        val platform = mockk<PlatformImpl>()
        val scaled = mockk<Pattern>(relaxed = true)
        val frame = mockk<Pattern>(relaxed = true)
        every { frame.width } returns 2560
        every { frame.height } returns 1440
        every { platform.getResizableBlankPattern() } returns scaled
        every { source.takeScreenshot() } returns frame
        every { source.takeFreshScreenshot() } returnsMany listOf(null, frame)
        ResizedScreenshotProvider(source, 0.5, platform).use { provider ->
            assertNull(provider.takeFreshScreenshot())
            assertSame(scaled, provider.takeFreshScreenshot())
        }
        verify(exactly = 0) { source.takeScreenshot() }
        verify(exactly = 1) { frame.resize(scaled, Size(1280, 720)) }
    }
}
