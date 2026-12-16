package app.showhow.ui.activity

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showhow.ActionEntry
import app.showhow.R
import app.showhow.ShowhowColors
import app.showhow.ui.ActionEntryCompactRow

@Composable
fun ActivityTab(
    appName: String,
    entries: List<ActionEntry>,
    highlighted: Boolean,
    onClear: () -> Unit,
    onOpenSends: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.activity_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = ShowhowColors.DeepSlate,
                )
                Text(
                    text = stringResource(R.string.activity_subtitle, appName),
                    style = MaterialTheme.typography.bodySmall,
                    color = ShowhowColors.MutedSlate,
                )
            }
            if (entries.isNotEmpty()) {
                TextButton(onClick = onClear) {
                    Text(stringResource(R.string.activity_clear), color = ShowhowColors.CoralError)
                }
            }
        }

        if (entries.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = ShowhowColors.CardSurface,
                border = BorderStroke(
                    width = if (highlighted) 3.dp else 1.dp,
                    color = if (highlighted) ShowhowColors.TealAccent else ShowhowColors.CardBorder,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("◷", fontSize = 32.sp, color = ShowhowColors.IndigoPrimary)
                    Text(
                        text = stringResource(R.string.activity_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = ShowhowColors.DeepSlate,
                    )
                    Text(
                        text = stringResource(R.string.activity_empty_body, appName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ShowhowColors.MutedSlate,
                    )
                }
            }
        } else {
            entries.forEachIndexed { idx, entry ->
                ActionEntryCard(entry = entry, highlighted = highlighted && idx == 0)
            }
        }

        OutlinedButton(
            onClick = onOpenSends,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Text(
                text = stringResource(
                    R.string.activity_inspect_btn,
                    stringResource(R.string.what_sends_button, appName),
                ),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun ActionEntryCard(entry: ActionEntry, highlighted: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = ShowhowColors.CardSurface,
        border = BorderStroke(
            width = if (highlighted) 3.dp else 1.dp,
            color = if (highlighted) ShowhowColors.TealAccent else ShowhowColors.CardBorder,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ActionEntryCompactRow(entry = entry)
            if (entry.stepHints.isNotEmpty()) {
                HorizontalDivider(color = ShowhowColors.CardBorder)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    entry.stepHints.forEachIndexed { idx, hint ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = "${idx + 1}.",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = ShowhowColors.IndigoPrimary,
                            )
                            Text(
                                text = hint,
                                style = MaterialTheme.typography.bodySmall,
                                color = ShowhowColors.DeepSlate,
                            )
                        }
                    }
                }
            }
        }
    }
}
