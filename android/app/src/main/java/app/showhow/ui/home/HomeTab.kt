package app.showhow.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.showhow.ActionEntry
import app.showhow.R
import app.showhow.ShowhowColors
import app.showhow.ui.ActionEntryCompactRow
import app.showhow.ui.SectionCard

@Composable
fun HomeTab(
    appName: String,
    isConnected: Boolean,
    recentAction: ActionEntry?,
    totalActionsCount: Int,
    highlightedStep: Int,
    onPrimaryAction: () -> Unit,
    onStartVoiceTour: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenSends: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = ShowhowColors.IndigoPrimary,
            border = if (highlightedStep == 0) BorderStroke(3.dp, ShowhowColors.TealBright) else null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(if (isConnected) R.string.home_ready_title else R.string.home_paused_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Text(
                    text = if (isConnected) {
                        stringResource(R.string.home_ready_body)
                    } else {
                        stringResource(R.string.home_paused_body, appName)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.9f),
                )
                Button(
                    onClick = onPrimaryAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ShowhowColors.TealBright,
                        contentColor = ShowhowColors.DeepSlate,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                ) {
                    Text(
                        text = if (isConnected) {
                            stringResource(R.string.home_ask_now, appName)
                        } else {
                            stringResource(R.string.open_accessibility_settings)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                OutlinedButton(
                    onClick = onStartVoiceTour,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.home_voice_tour_btn, appName),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        SectionCard(
            title = stringResource(R.string.home_last_task_title),
            trailingAction = if (totalActionsCount > 0) {
                {
                    TextButton(onClick = onOpenActivity) {
                        Text(
                            stringResource(R.string.home_see_all, totalActionsCount),
                            color = ShowhowColors.IndigoPrimary,
                        )
                    }
                }
            } else {
                null
            },
        ) {
            if (recentAction == null) {
                Text(
                    text = stringResource(R.string.home_no_tasks, appName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ShowhowColors.MutedSlate,
                )
            } else {
                ActionEntryCompactRow(entry = recentAction)
            }
        }

        SectionCard(title = stringResource(R.string.home_privacy_title)) {
            Text(
                text = stringResource(R.string.home_privacy_body, appName),
                style = MaterialTheme.typography.bodyMedium,
                color = ShowhowColors.MutedSlate,
            )
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = onOpenSends,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.what_sends_button, appName),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
