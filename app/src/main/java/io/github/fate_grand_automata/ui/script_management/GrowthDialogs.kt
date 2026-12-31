package io.github.fate_grand_automata.ui.script_management

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.util.OpenDocTreePersistable

@Composable
internal fun GrowthDialogs(controller: GrowthController) {
    val read = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        controller.result(GrowthPrompt.Target.Read, it)
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        controller.result(GrowthPrompt.Target.Save, it)
    }
    val tree = rememberLauncherForActivityResult(OpenDocTreePersistable()) {
        controller.result(GrowthPrompt.Target.Tree, it)
    }
    when (val prompt = controller.prompt) {
        null -> Unit

        is GrowthPrompt.Document -> LaunchedEffect(prompt) {
            if (!controller.take(prompt)) return@LaunchedEffect
            try {
                when (prompt.target) {
                    GrowthPrompt.Target.Read -> read.launch(arrayOf("*/*"))
                    GrowthPrompt.Target.Save -> save.launch("FGA-growth-${System.currentTimeMillis()}.zip")
                    GrowthPrompt.Target.Tree -> tree.launch(null)
                }
            } catch (_: ActivityNotFoundException) {
                controller.result(prompt.target, null)
            }
        }

        else -> GrowthDialog(prompt, controller::cancel)
    }
}

@Composable
internal fun GrowthDialog(prompt: GrowthPrompt, dismiss: () -> Unit) {
    val title = when (prompt) {
        is GrowthPrompt.Choose -> R.string.growth_export
        is GrowthPrompt.Confirm -> R.string.growth_import
        is GrowthPrompt.Folder -> R.string.archive_pick_folder
        else -> R.string.archive_title
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (prompt) {
                    is GrowthPrompt.Choose -> {
                        Text(stringResource(R.string.growth_export_privacy), Modifier.padding(bottom = 12.dp))
                        for (account in prompt.accounts) {
                            HorizontalDivider()
                            TextButton(
                                onClick = { prompt.result.complete(account) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("${account.exportName} · ${account.server} · ${account.owner.code.takeLast(6)}")
                            }
                        }
                    }

                    is GrowthPrompt.Confirm -> {
                        val file = prompt.report
                        Text(
                            stringResource(
                                R.string.growth_confirmation,
                                file.name, file.owner.server, file.owner.code.takeLast(6), file.first, file.last,
                                file.days, file.runs, file.outside,
                            ),
                            Modifier.padding(bottom = 12.dp),
                        )
                        Text(stringResource(R.string.growth_import_info))
                    }

                    is GrowthPrompt.Working -> {
                        Text(stringResource(R.string.growth_working), Modifier.padding(bottom = 12.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }

                    is GrowthPrompt.Message -> Text(stringResource(prompt.text))

                    is GrowthPrompt.Folder -> Text(stringResource(R.string.growth_folder))

                    is GrowthPrompt.Document -> Unit
                }
            }
        },
        confirmButton = {
            when (prompt) {
                is GrowthPrompt.Confirm -> TextButton(onClick = { prompt.result.complete(true) }) {
                    Text(stringResource(R.string.growth_import))
                }

                is GrowthPrompt.Folder -> TextButton(onClick = { prompt.result.complete(true) }) {
                    Text(stringResource(R.string.archive_pick_folder))
                }

                is GrowthPrompt.Message -> TextButton(onClick = dismiss) { Text(stringResource(android.R.string.ok)) }

                else -> Unit
            }
        },
        dismissButton = {
            if (prompt !is GrowthPrompt.Message && prompt !is GrowthPrompt.Working) {
                TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) }
            }
        },
    )
}
