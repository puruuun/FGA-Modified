package io.github.fate_grand_automata.ui.onboarding

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.PowerManager
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.PreferencesImpl
import io.github.fate_grand_automata.prefs.core.CompletedRunsHolder
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.util.StorageProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [32])
class PickDirectoryTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    @Test fun anotherSelectionIsDisabledUntilTheFolderRequestFails() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val core = PrefsCore(PrefMaker(app.getSharedPreferences("pick", Context.MODE_PRIVATE)), app)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val resolver = object : ContentResolver(app) {
            override fun takePersistableUriPermission(uri: Uri, modeFlags: Int) {
                entered.countDown()
                check(release.await(15, TimeUnit.SECONDS))
                throw SecurityException("permission denied")
            }
        }
        val storage = StorageProvider(
            core,
            object : ContextWrapper(app) {
                override fun getContentResolver() = resolver
            },
        )
        val vm = OnboardingViewModel(
            core,
            PreferencesImpl(core, CompletedRunsHolder()),
            storage,
            app.getSystemService(Context.POWER_SERVICE) as PowerManager,
        )
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    dispatchResult(requestCode, Uri.parse("content://test/tree/denied"))
                }
            }
        }
        val page = PickDirectory(vm)
        var finished = 0
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                FGATheme { Column { page.UI { finished++ } } }
            }
        }
        val label = app.getString(R.string.p_choose_folder_action)
        val button = compose.onNodeWithText(label)
        try {
            button.performClick()
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            button.assertIsNotEnabled()
        } finally {
            release.countDown()
        }
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText(label) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        button.assertIsEnabled()
        assertEquals(0, finished)
        assertEquals(null, storage.rootUri)
    }
}
