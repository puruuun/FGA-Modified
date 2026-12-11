package io.github.fate_grand_automata.ui

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import io.github.fate_grand_automata.scripts.capture.NameLegibility
import io.github.fate_grand_automata.scripts.capture.PlayerName

// #911
fun AnnotatedString.Builder.appendPlayerName(name: String, background: Color) {
    val backgroundArgb = background.toArgb()
    PlayerName.segments(name).forEach { segment ->
        val argb = segment.argb
        if (argb == null) {
            append(segment.text)
        } else {
            withStyle(SpanStyle(color = Color(NameLegibility.readable(argb, backgroundArgb)))) { append(segment.text) }
        }
    }
}

fun playerNameAnnotated(name: String, background: Color): AnnotatedString =
    buildAnnotatedString { appendPlayerName(name, background) }

fun playerNameInFormat(formatted: String, marker: String, name: String, background: Color): AnnotatedString {
    val at = formatted.indexOf(marker)
    if (at < 0) return AnnotatedString(formatted)
    return buildAnnotatedString {
        append(formatted.substring(0, at))
        appendPlayerName(name, background)
        append(formatted.substring(at + marker.length))
    }
}

const val PLAYER_NAME_MARKER = "\u0001"

@Composable
fun PlayerNameText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    autoSize: TextAutoSize? = null,
) {
    if (autoSize == null) {
        Text(text, modifier, color = color, style = style, maxLines = maxLines, overflow = overflow)
    } else {
        Text(
            text,
            modifier,
            color = color,
            style = style,
            maxLines = maxLines,
            overflow = overflow,
            autoSize = autoSize,
        )
    }
}

@Composable
fun PlayerNameText(
    name: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    background: Color = MaterialTheme.colorScheme.surface,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    autoSize: TextAutoSize? = null,
) = PlayerNameText(playerNameAnnotated(name, background), modifier, style, color, maxLines, overflow, autoSize)
