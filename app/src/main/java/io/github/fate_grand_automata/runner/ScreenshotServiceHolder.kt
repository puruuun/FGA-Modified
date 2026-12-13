package io.github.fate_grand_automata.runner

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.annotation.VisibleForTesting
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.scopes.ServiceScoped
import io.github.fate_grand_automata.imaging.ImageReaderScreenshotService
import io.github.fate_grand_automata.imaging.MediaProjectionMirror
import io.github.fate_grand_automata.imaging.ScreencapScreenshotService
import io.github.fate_grand_automata.imaging.ScreencapSource
import io.github.fate_grand_automata.imaging.StoppableScreenshotService
import io.github.fate_grand_automata.root.RootScreencapSource
import io.github.fate_grand_automata.root.SuperUser
import io.github.fate_grand_automata.scripts.FgoCaptureGeometry
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.fate_grand_automata.scripts.prefs.wantsMediaProjectionToken
import io.github.fate_grand_automata.shizuku.ShizukuConnection
import io.github.fate_grand_automata.shizuku.ShizukuScreencapSource
import io.github.fate_grand_automata.shizuku.ShizukuScreenshotService
import io.github.fate_grand_automata.util.CutoutManager
import io.github.fate_grand_automata.util.DisplayHelper
import io.github.fate_grand_automata.util.StorageProvider
import io.github.lib_automata.ColorManager
import io.github.lib_automata.Pattern
import io.github.lib_automata.PlatformImpl
import io.github.lib_automata.ResizedScreenshotProvider
import io.github.lib_automata.ScreenshotService
import io.github.lib_automata.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import kotlin.math.roundToInt

internal enum class CaptureSource { Shizuku, Root, MediaProjection }

internal fun captureSource(prefs: IPreferences) = when {
    prefs.useShizuku -> CaptureSource.Shizuku
    prefs.useRootForScreenshots -> CaptureSource.Root
    else -> CaptureSource.MediaProjection
}

@ServiceScoped
class ScreenshotServiceHolder @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val prefs: IPreferences,
    private val storageProvider: StorageProvider,
    private val display: DisplayHelper,
    private val colorManager: ColorManager,
    private val mediaProjectionManager: MediaProjectionManager,
    private val platformImpl: PlatformImpl,
    private val cutoutManager: CutoutManager,
    private val shizukuConnection: ShizukuConnection,
) : AutoCloseable {
    var screenshotService: ScreenshotService? = null
        private set

    fun prepareScreenshotService() {
        val metrics = display.metrics
        val geometry = FgoCaptureGeometry.forLandscape(
            Size(metrics.widthPixels, metrics.heightPixels),
            cutoutManager::getCutoutAppliedRegion,
        )
        val scale = geometry.scale

        screenshotService = try {
            when (captureSource(prefs)) {
                CaptureSource.Shizuku -> ShizukuScreenshotService(
                    context,
                    storageProvider,
                    shizukuConnection,
                    colorManager,
                    geometry.captureSize,
                    fallback = { screencapService(ShizukuScreencapSource(shizukuConnection), scale) },
                )

                CaptureSource.Root -> screencapService(RootScreencapSource(SuperUser()), scale)

                CaptureSource.MediaProjection -> mediaProjectionService(geometry.captureSize, scale, metrics.densityDpi)
            }
        } catch (e: Exception) {
            Timber.e(e, "Error preparing screenshot service")
            null
        }
    }

    private fun screencapService(source: ScreencapSource, scale: Double): ScreenshotService =
        ResizedScreenshotProvider(ScreencapScreenshotService(source, colorManager), scale, platformImpl)

    private fun mediaProjectionService(scaledSize: Size, scale: Double, densityDpi: Int): ScreenshotService? {
        // Cloning the Intent allows reuse.
        // Otherwise, the Intent gets consumed and MediaProjection cannot be started multiple times.
        val token = ScriptRunnerService.mediaProjectionToken?.clone() as Intent

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // not allowed to reuse tokens on Android 14
            ScriptRunnerService.mediaProjectionToken = null
        }

        val mediaProjection =
            mediaProjectionManager.getMediaProjection(Activity.RESULT_OK, token)

        if (mediaProjection == null) {
            Timber.e("MediaProjection is null, cannot prepare screenshot service")

            return null
        }

        val scaledDensity = (densityDpi / scale).roundToInt()

        return ImageReaderScreenshotService(
            colorManager,
            MediaProjectionMirror(context, mediaProjection, scaledSize, scaledDensity, storageProvider),
        )
    }

    /**
     * Returns true in MediaProjection mode when there is no live capture session (either none was
     * prepared yet or its projection stopped). Root mode never needs screen capture consent.
     */
    fun needsNewConsent(): Boolean = prefs.wantsMediaProjectionToken &&
        (screenshotService == null || (screenshotService as? StoppableScreenshotService)?.isStopped == true)

    @VisibleForTesting
    internal fun setScreenshotServiceForTest(service: ScreenshotService?) {
        screenshotService = service
    }

    override fun close() {
        screenshotService?.close()
        screenshotService = null
    }

    /** Does not prepare a service or consume a new MediaProjection token. Caller closes the owned frame. */
    suspend fun takeFullDisplayScreenshot(): Pattern? {
        val service = screenshotService ?: return null
        val metrics = display.metrics
        val size = Size(metrics.widthPixels, metrics.heightPixels)
        val density = metrics.densityDpi
        return withContext(NonCancellable + Dispatchers.Default) {
            when (service) {
                is ImageReaderScreenshotService -> service.takeFullDisplayScreenshot(size, density)
                is ResizedScreenshotProvider -> service.takeFullDisplayScreenshot()
                else -> null
            }
        }
    }

    /**
     * [takeFullDisplayScreenshot] with a way to a newer full-display frame before the restore (see
     * [ImageReaderScreenshotService.withFullDisplayFrames]); root takes a new screencap for each.
     * Null without a service that can take one.
     */
    suspend fun <T> withFullDisplayFrames(block: (first: Pattern, next: () -> Pattern?) -> T): T? {
        val service = screenshotService ?: return null
        val metrics = display.metrics
        val size = Size(metrics.widthPixels, metrics.heightPixels)
        val density = metrics.densityDpi
        return withContext(NonCancellable + Dispatchers.Default) {
            when (service) {
                is ImageReaderScreenshotService -> service.withFullDisplayFrames(size, density, block)

                is ResizedScreenshotProvider -> block(service.takeFullDisplayScreenshot()) {
                    service.takeFullDisplayScreenshot()
                }

                else -> null
            }
        }
    }

    fun resizeCapture() {
        val service = screenshotService ?: return
        val metrics = display.metrics
        val geometry = FgoCaptureGeometry.forLandscape(
            Size(metrics.widthPixels, metrics.heightPixels),
            cutoutManager::getCutoutAppliedRegion,
        )
        when (service) {
            is ImageReaderScreenshotService -> service.resize(
                geometry.captureSize,
                (metrics.densityDpi / geometry.scale).roundToInt(),
            )

            is ResizedScreenshotProvider -> service.resize(geometry.scale)
        }
    }
}
