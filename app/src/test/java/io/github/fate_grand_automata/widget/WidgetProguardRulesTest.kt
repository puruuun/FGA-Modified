package io.github.fate_grand_automata.widget

import android.appwidget.AppWidgetProvider
import io.github.fate_grand_automata.repoInput
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetProguardRulesTest {
    private val rules = repoInput("fga.proguardRules").readText()

    @Test fun glanceKeepRulesAreRemoved() {
        assertFalse(rules.contains("androidx.glance"))
    }

    @Test fun plainWidgetReceiversUseAppWidgetProviderAndKeepTheirNames() {
        assertTrue(AppWidgetProvider::class.java.isAssignableFrom(ServiceWidgetReceiver::class.java))
        assertTrue(AppWidgetProvider::class.java.isAssignableFrom(ApWidgetReceiver::class.java))
        assertTrue(rules.contains("-keep class * extends android.appwidget.AppWidgetProvider { <init>(); }"))
        assertTrue(rules.contains("-keep class io.github.fate_grand_automata.widget.StopServiceReceiver { <init>(); }"))
        assertTrue(rules.contains("-keep class io.github.fate_grand_automata.widget.ApWidgetNavReceiver { <init>(); }"))
        assertTrue(
            rules.contains("-keep class io.github.fate_grand_automata.widget.ToggleCaptureReceiver { <init>(); }"),
        )
        assertTrue(
            rules.contains("-keep class io.github.fate_grand_automata.widget.WidgetRestoreReceiver { <init>(); }"),
        )
    }

    @Test fun stopReceiverIsNotExported() {
        val manifest = repoInput("fga.appManifest").readText()
        val block = manifest.substringAfter("android:name=\".widget.StopServiceReceiver\"").substringBefore("/>")
        assertTrue(block.contains("android:exported=\"false\""))
        val capture = manifest.substringAfter("android:name=\".widget.ToggleCaptureReceiver\"").substringBefore("/>")
        assertTrue(capture.contains("android:exported=\"false\""))
    }
}
