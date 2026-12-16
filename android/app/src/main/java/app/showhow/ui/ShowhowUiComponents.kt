package app.showhow.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.showhow.ActionEntry
import app.showhow.ActionOutcome
import app.showhow.R
import app.showhow.ShowhowColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SectionCard(
    title: String,
    subtitle: String? = null,
    highlighted: Boolean = false,
    trailingAction: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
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
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = ShowhowColors.DeepSlate,
                    )
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = ShowhowColors.MutedSlate,
                        )
                    }
                }
                trailingAction?.invoke()
            }
            content()
        }
    }
}

@Composable
fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = ShowhowColors.DeepSlate,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = ShowhowColors.MutedSlate,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = ShowhowColors.TealAccent,
            ),
        )
    }
}

@Composable
fun ActionEntryCompactRow(entry: ActionEntry) {
    val modeText = stringResource(R.string.mode_ai)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = ShowhowColors.DeepSlate,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(
                    R.string.activity_steps_meta,
                    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(entry.startedAtMs)),
                    entry.stepHints.size,
                    modeText,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = ShowhowColors.MutedSlate,
            )
        }
        OutcomePill(entry.outcome)
    }
}

@Composable
fun OutcomePill(outcome: ActionOutcome) {
    val (bg, fg, labelRes) = when (outcome) {
        ActionOutcome.COMPLETED -> Triple(ShowhowColors.TealSoft, ShowhowColors.TealDark, R.string.outcome_completed)
        ActionOutcome.ACTIVE -> Triple(ShowhowColors.IndigoSoft, ShowhowColors.IndigoDark, R.string.outcome_active)
        ActionOutcome.BLOCKED -> Triple(ShowhowColors.CoralSoft, ShowhowColors.CoralError, R.string.outcome_blocked)
        ActionOutcome.ENDED_EARLY -> Triple(ShowhowColors.AmberSoft, ShowhowColors.AmberWarn, R.string.outcome_ended_early)
        ActionOutcome.STOPPED -> Triple(ShowhowColors.IvoryBg, ShowhowColors.MutedSlate, R.string.outcome_stopped)
    }
    Surface(shape = RoundedCornerShape(999.dp), color = bg) {
        Text(
            text = stringResource(labelRes),
            color = fg,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
