package io.github.fate_grand_automata.ui

import android.app.Application
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val CONFIG_EXTRA = "android.media.projection.extra.EXTRA_MEDIA_PROJECTION_CONFIG"

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class StartMediaProjectionTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    private fun request(): Intent = StartMediaProjection().createIntent(context, Unit)

    @Test
    @Config(sdk = [34, 35, 36])
    fun requestsOnlyTheDefaultDisplay() {
        val config = request().getParcelableExtra(CONFIG_EXTRA, MediaProjectionConfig::class.java)

        assertThat(config).isEqualTo(MediaProjectionConfig.createConfigForDefaultDisplay())
    }

    @Test
    @Config(sdk = [33])
    fun android13KeepsTheSystemCaptureRequest() {
        val intent = request()
        val system = context.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent()

        assertThat(intent.filterEquals(system)).isTrue()
        assertThat(intent.hasExtra(CONFIG_EXTRA)).isFalse()
    }
}
