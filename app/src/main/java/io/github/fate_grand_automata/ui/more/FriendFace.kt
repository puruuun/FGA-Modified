package io.github.fate_grand_automata.ui.more

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.fate_grand_automata.ui.log.LocalLogIconLoader
import io.github.fate_grand_automata.ui.log.LogIconLoader
import io.github.fate_grand_automata.util.portraits.SupportAssetMetadata
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

internal fun equipmentFaceUrl(url: String?): String? {
    if (url == null) return null
    val face = url.replace("/Faces/", "/EquipFaces/")
    return face.takeIf { SupportAssetMetadata.validUrl(it, "EquipFaces") }
}

@Composable
internal fun FriendFace(id: Long, url: String?, equipment: Boolean, requests: Semaphore) {
    val context = LocalContext.current
    val size = if (equipment) Modifier.size(60.dp, 60.dp * (68f / 150f)) else Modifier.size(40.dp)
    val kind = if (equipment) "equipFaces" else "servants"
    val address = remember(url, equipment) {
        if (equipment) equipmentFaceUrl(url) else url?.takeIf { SupportAssetMetadata.validUrl(it, "Faces") }
    }
    var file by remember(kind, id, address) { mutableStateOf<File?>(null) }
    LaunchedEffect(kind, id, address) {
        file = requests.withPermit { LogIconLoader.files(context, kind).resolve(id, address) }
    }
    Box(
        size.clip(RoundedCornerShape(if (equipment) 3.dp else 4.dp)).testTag(if (equipment) "ce-face" else "portrait"),
    ) {
        file?.let {
            AsyncImage(
                it.toURI().toString(),
                contentDescription = null,
                imageLoader = LocalLogIconLoader.current ?: LogIconLoader.get(context),
                modifier = Modifier.fillMaxSize().testTag("friend-face-ready"),
            )
        }
    }
}
