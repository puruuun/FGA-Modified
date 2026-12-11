package io.github.fate_grand_automata.sensing

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.di.script.ScriptsModule
import io.github.fate_grand_automata.runner.RunEngines
import io.github.fate_grand_automata.scripts.modules.BondCrop
import io.github.fate_grand_automata.scripts.modules.EngineBondField
import io.github.fate_grand_automata.scripts.modules.EngineBondUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineGiftField
import io.github.fate_grand_automata.scripts.modules.EngineGiftUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineSkillField
import io.github.fate_grand_automata.scripts.modules.EngineSkillUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineTurnsField
import io.github.fate_grand_automata.scripts.modules.EngineTurnsUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyField
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyUnknownReason
import io.github.fate_grand_automata.scripts.modules.NoBondEngine
import io.github.fate_grand_automata.scripts.modules.NoGiftCountEngine
import io.github.fate_grand_automata.scripts.modules.NoNpTurnsEngine
import io.github.fate_grand_automata.scripts.modules.NoSkillLevelEngine
import io.github.fate_grand_automata.scripts.modules.NoWeeklyEngine
import io.github.fate_grand_automata.scripts.modules.RunEndingWeeklyEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.NoSupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.NoSupportScoreEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Proxy
import java.util.Properties
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class SupportScoreEngineBindingTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    @Test fun `without the engine the engine is never created`() {
        var created = 0
        val engine = supportScoreEngineFor(false) {
            created++
            error("created without the engine")
        }
        assertSame(NoSupportScoreEngine, engine)
        assertEquals(0, created)
    }

    @Test fun `a build with the engine creates it`() {
        val made = object : SupportScoreEngine by NoSupportScoreEngine {}
        assertSame(made, supportScoreEngineFor(true) { made })
    }

    @Test fun `the script provider binds the engine exactly when this build carries it`() {
        val engine = ScriptsModule.provideSupportScoreEngine(
            context,
            ExitManager(),
            ScriptsModule.provideNativeReader(),
        )
        if (BuildConfig.NATIVE_READER) {
            assertIs<RustSupportScoreEngine>(engine)
            engine.close()
        } else {
            assertSame(NoSupportScoreEngine, engine)
            assertFalse(engine.available)
        }
    }

    @Test fun `the NP level engine is the run's score engine when it reads levels, and none otherwise`() {
        assertSame(NoSupportNpLevelEngine, supportNpLevelEngineFor(NoSupportScoreEngine))
        assertSame(
            NoSupportNpLevelEngine,
            supportNpLevelEngineFor(object : SupportScoreEngine by NoSupportScoreEngine {}),
        )
        val rust = RustSupportScoreEngine(RustScoreNative, { File("unused.onnx") })
        assertSame<Any>(rust, supportNpLevelEngineFor(rust))
    }

    @Test fun `the script provider gives the NP level engine exactly when this build carries the engine`() {
        val scoreEngine = ScriptsModule.provideSupportScoreEngine(
            context,
            ExitManager(),
            ScriptsModule.provideNativeReader(),
        )
        val npEngine = ScriptsModule.provideSupportNpLevelEngine(scoreEngine)
        if (BuildConfig.NATIVE_READER) {
            assertSame<Any>(scoreEngine, npEngine)
            scoreEngine.close()
        } else {
            assertSame(NoSupportNpLevelEngine, npEngine)
        }
    }

    @Test fun `without the engine the stop check is never read`() {
        val engine = supportScoreEngine(context, nativeReader = false) { error("stop check read") }
        assertSame(NoSupportScoreEngine, engine)
    }

    // #774
    @Test fun `with the flag on the score provider builds the Rust engine and the NP provider hands on that object`() {
        val scoreEngine = ScriptsModule.provideSupportScoreEngine(context, ExitManager(), nativeReader = true)
        assertIs<RustSupportScoreEngine>(scoreEngine)
        assertSame<Any>(scoreEngine, ScriptsModule.provideSupportNpLevelEngine(scoreEngine))
        assertSame<Any>(scoreEngine, ScriptsModule.provideSkillLevelEngine(scoreEngine))
        assertSame<Any>(scoreEngine, ScriptsModule.provideNpTurnsEngine(scoreEngine))
        assertSame<Any>(scoreEngine, ScriptsModule.provideBondEngine(scoreEngine))
        assertSame<Any>(scoreEngine, (ScriptsModule.provideWeeklyEngine(scoreEngine) as RunEndingWeeklyEngine).engine)
        assertSame<Any>(scoreEngine, ScriptsModule.provideGiftCountEngine(scoreEngine))
        scoreEngine.close()
    }

    @Test fun `with the flag off both providers give the no-op engines`() {
        val scoreEngine = ScriptsModule.provideSupportScoreEngine(context, ExitManager(), nativeReader = false)
        assertSame(NoSupportScoreEngine, scoreEngine)
        assertSame(NoSupportNpLevelEngine, ScriptsModule.provideSupportNpLevelEngine(scoreEngine))
        val noNpLevels = object : SupportScoreEngine by NoSupportScoreEngine {}
        assertSame(NoSupportNpLevelEngine, ScriptsModule.provideSupportNpLevelEngine(noNpLevels))
        assertSame(NoSkillLevelEngine, ScriptsModule.provideSkillLevelEngine(scoreEngine))
        assertSame(NoSkillLevelEngine, ScriptsModule.provideSkillLevelEngine(noNpLevels))
        assertSame(NoNpTurnsEngine, ScriptsModule.provideNpTurnsEngine(scoreEngine))
        assertSame(NoNpTurnsEngine, ScriptsModule.provideNpTurnsEngine(noNpLevels))
        assertSame(NoBondEngine, ScriptsModule.provideBondEngine(scoreEngine))
        assertSame(NoBondEngine, ScriptsModule.provideBondEngine(noNpLevels))
        assertSame(NoWeeklyEngine, (ScriptsModule.provideWeeklyEngine(scoreEngine) as RunEndingWeeklyEngine).engine)
        assertSame(NoWeeklyEngine, (ScriptsModule.provideWeeklyEngine(noNpLevels) as RunEndingWeeklyEngine).engine)
        assertSame(NoGiftCountEngine, ScriptsModule.provideGiftCountEngine(scoreEngine))
        assertSame(NoGiftCountEngine, ScriptsModule.provideGiftCountEngine(noNpLevels))
    }

    @Test fun `the flag the providers get is the build's`() {
        assertEquals(BuildConfig.NATIVE_READER, ScriptsModule.provideNativeReader())
    }

    @Test fun `one release at the run's end closes both ports of the provided engine`() {
        val scoreEngine = ScriptsModule.provideSupportScoreEngine(context, ExitManager(), nativeReader = true)
        val npEngine = ScriptsModule.provideSupportNpLevelEngine(scoreEngine)
        val skillEngine = ScriptsModule.provideSkillLevelEngine(scoreEngine)
        val turnsEngine = ScriptsModule.provideNpTurnsEngine(scoreEngine)
        val bondEngine = ScriptsModule.provideBondEngine(scoreEngine)
        val weeklyEngine = (ScriptsModule.provideWeeklyEngine(scoreEngine) as RunEndingWeeklyEngine).engine
        val giftEngine = ScriptsModule.provideGiftCountEngine(scoreEngine)
        val closes = AtomicInteger()
        val counted = object : SupportScoreEngine by scoreEngine {
            override fun close() {
                closes.incrementAndGet()
                scoreEngine.close()
            }
        }
        val runEngines = RunEngines()
        runEngines.attach(counted)
        runEngines.release()
        runEngines.release()
        assertEquals(1, closes.get())
        assertEquals(RustSupportScoreEngine.CLOSED, npEngine.unavailableReason)
        val read = npEngine.readNpLevel(unusedPattern)
        assertEquals(EngineNpField.Unknown(EngineNpUnknownReason.Unavailable), read.field)
        assertEquals(RustSupportScoreEngine.CLOSED, read.detail)
        assertEquals(RustSupportScoreEngine.CLOSED, scoreEngine.unavailableReason)
        assertEquals(RustSupportScoreEngine.CLOSED, skillEngine.unavailableReason)
        val skill = skillEngine.readSkillLevel(unusedPattern, SkillLevelCrop.SkillPanel)
        assertEquals(EngineSkillField.Unknown(EngineSkillUnknownReason.Unavailable), skill.field)
        assertEquals(RustSupportScoreEngine.CLOSED, skill.detail)
        val turns = turnsEngine.readNpTurns(unusedPattern)
        assertEquals(EngineTurnsField.Unknown(EngineTurnsUnknownReason.Unavailable), turns.field)
        assertEquals(RustSupportScoreEngine.CLOSED, turns.detail)
        val bond = bondEngine.readBond(unusedPattern, BondCrop.Gain)
        assertEquals(EngineBondField.Unknown(EngineBondUnknownReason.Unavailable), bond.field)
        assertEquals(RustSupportScoreEngine.CLOSED, bond.detail)
        val weekly = weeklyEngine.readWeekly(unusedPattern, WeeklyCrop.Name)
        assertEquals(EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.Unavailable), weekly.field)
        assertEquals(RustSupportScoreEngine.CLOSED, weekly.detail)
        val gift = giftEngine.readGiftCount(unusedPattern)
        assertEquals(EngineGiftField.Unknown(EngineGiftUnknownReason.Unavailable), gift.field)
        assertEquals(RustSupportScoreEngine.CLOSED, gift.detail)
        assertNull(scoreEngine.loadTime)
    }

    private val unusedPattern = Proxy.newProxyInstance(Pattern::class.java.classLoader, arrayOf(Pattern::class.java)) {
            _,
            method,
            _,
        ->
        error("the closed engine touched the crop: ${method.name}")
    } as Pattern

    @Test fun `NATIVE_READER is true exactly when the variant packages the model`() {
        val pin = Properties().apply { File(System.getProperty("fga.ocrModelPin")!!).inputStream().use { load(it) } }
        val model = pin.getProperty("file")!!.trim()
        val packaged = context.assets.list("ocr").orEmpty().contains(model)
        assertEquals(packaged, BuildConfig.NATIVE_READER)
    }

    // #795
    @Test fun `the Korean model is packaged exactly when NATIVE_READER is true`() {
        val pin = Properties().apply {
            File(System.getProperty("fga.koreanOcrModelPin")!!).inputStream().use { load(it) }
        }
        val model = pin.getProperty("file")!!.trim()
        val assets = context.assets.list("ocr").orEmpty()
        assertEquals(assets.contains(model), BuildConfig.NATIVE_READER)
        assertEquals(assets.contains("korean-ocr-model.properties"), BuildConfig.NATIVE_READER)
        assertEquals("ocr/korean-ocr-model.properties", RustSupportScoreEngine.KOREAN_PIN_ASSET)
        assertFalse(RustSupportScoreEngine.modelDir(context) == RustSupportScoreEngine.koreanModelDir(context))
    }
}
