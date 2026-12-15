package io.github.fate_grand_automata.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.SUMMON_TICKET_ID

internal data class HomeIcon(@param:DrawableRes val drawable: Int, val tint: Color?)

internal val GoldAppleTint = Color(0xFFC99A12)
internal val SilverAppleTint = Color(0xFF8A919C)
internal val BronzeAppleTint = Color(0xFFA0653A)
internal val BlueAppleTint = Color(0xFF3F78C9)

internal fun homeResourceIcon(key: String): HomeIcon? = when (key) {
    "2" -> HomeIcon(R.drawable.home_res_quartz, null)
    "16" -> HomeIcon(R.drawable.home_res_quartz_fragment, null)
    SUMMON_TICKET_ID.toString() -> HomeIcon(R.drawable.home_res_summon_ticket, null)
    "1" -> HomeIcon(R.drawable.home_res_qp, null)
    "100" -> HomeIcon(R.drawable.home_res_apple, GoldAppleTint)
    "101" -> HomeIcon(R.drawable.home_res_apple, SilverAppleTint)
    "102" -> HomeIcon(R.drawable.home_res_apple, BronzeAppleTint)
    "104" -> HomeIcon(R.drawable.home_res_apple, BlueAppleTint)
    else -> null
}

internal fun changesIconTag(key: String) = "home-changes-icon:$key"

@Composable
internal fun HomeResourceIcon(icon: HomeIcon, key: String, description: String, modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(icon.drawable),
        contentDescription = description,
        tint = icon.tint ?: MaterialTheme.colorScheme.primary,
        modifier = modifier.size(22.dp).testTag(changesIconTag(key)),
    )
}
