package io.github.fate_grand_automata.ui.battle_config_item

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import io.github.fate_grand_automata.ui.prefs.PreferenceGroupHeader

internal const val EDITOR_CARD_TAG = "editor_card"
internal const val EDITOR_TITLE_TAG = "editor_title"
internal const val CARD_PRIORITY_CHIP_TAG = "card_priority_chip"

internal fun Modifier.editorCardTag(): Modifier = testTag(EDITOR_CARD_TAG)

@Composable
internal fun EditorSectionTitle(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.testTag(EDITOR_TITLE_TAG),
    )
}

@Composable
internal fun EditorGroupHeader(title: String) {
    PreferenceGroupHeader(
        title = title,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.testTag(EDITOR_TITLE_TAG),
    )
}
