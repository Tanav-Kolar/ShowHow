package app.showhow

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import app.showhow.net.Destination
import app.showhow.sanitizer.AuditEntry
import app.showhow.sanitizer.LogEntry
import app.showhow.sanitizer.Outcome
import app.showhow.sanitizer.SanitizedScreen
import app.showhow.sanitizer.Sanitizer
import app.showhow.sanitizer.SendLog
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "What Showhow sends" screen (ships in all builds).
 * Displays the in-memory [SendLog] buffer with a raw-vs-sent audit view.
 */
class SendsActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ENTRY_ID = "entry_id"
        const val EXTRA_NO_WINDOW = "no_window"
    }

    private var initialEntryId by mutableStateOf<Long?>(null)
    private var noWindowNotice by mutableStateOf(false)

    override fun attachBaseContext(newBase: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            super.attachBaseContext(Prefs.localizedContext(newBase))
        } else {
            super.attachBaseContext(newBase)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        initialEntryId = intent.getLongExtra(EXTRA_ENTRY_ID, -1L).takeIf { it > 0 }
        noWindowNotice = intent.getBooleanExtra(EXTRA_NO_WINDOW, false)
        setContent { ShowhowTheme { Surface(Modifier.fillMaxSize(), color = ShowhowColors.IvoryBg) { SendsScreen() } } }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        initialEntryId = intent.getLongExtra(EXTRA_ENTRY_ID, -1L).takeIf { it > 0 }
        noWindowNotice = intent.getBooleanExtra(EXTRA_NO_WINDOW, false)
    }

    @Composable
    private fun SendsScreen() {
        val entries = SendLog.entries
        var selectedId by remember(initialEntryId) { mutableStateOf(initialEntryId) }
        val selectedEntry = selectedId?.let { id -> entries.firstOrNull { it.id == id } }

        if (selectedEntry != null) {
            BackHandler { selectedId = null }
            EntryDetail(entry = selectedEntry, onBack = { selectedId = null })
            return
        }

        val appName = stringResource(R.string.app_name)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.sends_title, appName),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (entries.isNotEmpty()) {
                        OutlinedButton(onClick = {
                            SendLog.clear()
                            selectedId = null
                        }) {
                            Text(stringResource(R.string.sends_clear))
                        }
                    }
                    TextButton(onClick = ::finish) {
                        Text(stringResource(R.string.sends_back))
                    }
                }
            }

            // Banner while Destination is NONE
            if (entries.all { it.destination == Destination.NONE }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFFFFF8D6), RoundedCornerShape(12.dp))
                        .border(1.dp, Color(0xFFE0B800), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                ) {
                    Text(
                        stringResource(R.string.sends_banner_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF332900),
                    )
                }
            }

            if (noWindowNotice) {
                Text(
                    stringResource(R.string.sends_no_window),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (entries.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.sends_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(entries, key = { it.id }) { entry ->
                        EntryRow(entry = entry, onClick = { selectedId = entry.id })
                    }
                }
            }
        }
    }

    @Composable
    private fun EntryRow(entry: LogEntry, onClick: () -> Unit) {
        val label = remember(entry.packageName) { resolveAppLabel(entry.packageName) }
        val time = remember(entry.atMs) {
            SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.atMs))
        }
        val seen = entry.audit.size
        val sent = entry.audit.count { it.outcome != Outcome.DROPPED }
        val masked = entry.audit.count { it.outcome == Outcome.MASKED }
        val dropped = entry.audit.count { it.outcome == Outcome.DROPPED }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 2.dp,
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(label, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text(time, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (label != entry.packageName) {
                    Text(
                        entry.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (entry.blocked) {
                    Text(
                        stringResource(R.string.sends_blocked_label, entry.reason ?: "blocked"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Medium,
                    )
                } else if (entry.destination != Destination.NONE) {
                    val destLabel = when (entry.destination) {
                        Destination.SERVER -> "SERVER"
                        Destination.ON_DEVICE -> "ON-DEVICE"
                        Destination.NONE -> "LOCAL"
                    }
                    val meta = listOfNotNull(
                        "$destLabel · ${entry.kind}",
                        entry.responseSummary?.takeIf { it.isNotEmpty() },
                    ).joinToString(" · ")
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (entry.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                } else {
                    Text(
                        stringResource(R.string.sends_counts_label, seen, sent, masked, dropped),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }

    @Composable
    private fun EntryDetail(entry: LogEntry, onBack: () -> Unit) {
        val appLabel = remember(entry.packageName) { resolveAppLabel(entry.packageName) }
        var tabIndex by remember { mutableIntStateOf(0) }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(appLabel, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(entry.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = onBack) {
                    Text(stringResource(R.string.sends_back))
                }
            }

            Spacer(Modifier.height(8.dp))

            TabRow(selectedTabIndex = tabIndex) {
                Tab(
                    selected = tabIndex == 0,
                    onClick = { tabIndex = 0 },
                    text = { Text(stringResource(R.string.sends_tab_sent)) },
                )
                Tab(
                    selected = tabIndex == 1,
                    onClick = { tabIndex = 1 },
                    text = { Text(stringResource(R.string.sends_tab_diff)) },
                )
                Tab(
                    selected = tabIndex == 2,
                    onClick = { tabIndex = 2 },
                    text = { Text(stringResource(R.string.sends_tab_layout)) },
                )
            }

            Spacer(Modifier.height(12.dp))

            when (tabIndex) {
                0 -> SentTab(entry)
                1 -> ScreenVsSentTab(entry.audit)
                2 -> LayoutWireframeTab(entry.audit)
            }
        }
    }

    @Composable
    private fun SentTab(entry: LogEntry) {
        val pretty = remember(entry.payloadJson) {
            entry.payloadJson?.let { raw ->
                runCatching {
                    val parsed = Json.decodeFromString(SanitizedScreen.serializer(), raw)
                    Sanitizer.toPrettyJson(parsed)
                }.getOrElse {
                    runCatching {
                        val prettyJson = Json { prettyPrint = true }
                        prettyJson.encodeToString(
                            kotlinx.serialization.json.JsonElement.serializer(),
                            Json.parseToJsonElement(raw),
                        )
                    }.getOrDefault(raw)
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (entry.blocked) {
                Text(
                    stringResource(R.string.sends_blocked_label, entry.reason ?: "blocked"),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (pretty != null) {
                Button(onClick = {
                    // Copy payload JSON only — never raw text.
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("showhow_payload", pretty))
                    Toast.makeText(this@SendsActivity, getString(R.string.sends_copied), Toast.LENGTH_SHORT).show()
                }) {
                    Text(stringResource(R.string.sends_copy_payload))
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFFF4F4F6), RoundedCornerShape(8.dp))
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = pretty,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = Color(0xFF1A1A1A),
                    )
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun ScreenVsSentTab(audit: List<AuditEntry>) {
        var filter by remember { mutableStateOf<Outcome?>(null) }
        val filtered = remember(audit, filter) {
            if (filter == null) audit else audit.filter { it.outcome == filter }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("All (${audit.size})") })
                FilterChip(
                    selected = filter == Outcome.KEPT,
                    onClick = { filter = Outcome.KEPT },
                    label = { Text("Kept (${audit.count { it.outcome == Outcome.KEPT }})") },
                )
                FilterChip(
                    selected = filter == Outcome.MASKED,
                    onClick = { filter = Outcome.MASKED },
                    label = { Text("Masked (${audit.count { it.outcome == Outcome.MASKED }})") },
                )
                FilterChip(
                    selected = filter == Outcome.DROPPED,
                    onClick = { filter = Outcome.DROPPED },
                    label = { Text("Dropped (${audit.count { it.outcome == Outcome.DROPPED }})") },
                )
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.elementId }) { item ->
                    AuditRow(item)
                    HorizontalDivider()
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun AuditRow(entry: AuditEntry) {
        val rawLabel = entry.rawText?.takeIf { it.isNotBlank() }
            ?: entry.rawDesc?.takeIf { it.isNotBlank() }
            ?: "(empty)"
        val sentText = entry.sentLabel ?: "dropped"

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "#${entry.elementId} · ${entry.role}${entry.n?.let { " → n=$it" } ?: ""}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    entry.outcome.name,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = when (entry.outcome) {
                        Outcome.KEPT -> Color(0xFF1B5E20)
                        Outcome.MASKED -> Color(0xFF9E6B00)
                        Outcome.DROPPED -> Color(0xFFB71C1C)
                    },
                )
            }

            val annotatedRaw = buildAnnotatedString {
                if (entry.maskedSpans.isEmpty()) {
                    if (entry.outcome == Outcome.DROPPED) {
                        withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = Color.Gray)) {
                            append(rawLabel)
                        }
                    } else {
                        append(rawLabel)
                    }
                } else {
                    var cursor = 0
                    for (span in entry.maskedSpans) {
                        val start = span.first.coerceIn(0, rawLabel.length)
                        val end = (span.last + 1).coerceIn(start, rawLabel.length)
                        if (start > cursor) append(rawLabel.substring(cursor, start))
                        if (end > start) {
                            withStyle(SpanStyle(background = Color(0xFFFFE082), fontWeight = FontWeight.Bold)) {
                                append(rawLabel.substring(start, end))
                            }
                        }
                        cursor = end
                    }
                    if (cursor < rawLabel.length) append(rawLabel.substring(cursor))
                }
            }

            Text(
                text = buildAnnotatedString {
                    append(annotatedRaw)
                    append("  →  ")
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)) {
                        append(sentText)
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
            )

            if (entry.rules.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    entry.rules.forEach { rule ->
                        Box(
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(rule.id, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun LayoutWireframeTab(audit: List<AuditEntry>) {
        var blurMasked by remember { mutableStateOf(true) }
        var showDropped by remember { mutableStateOf(false) }
        var selected by remember { mutableStateOf<AuditEntry?>(null) }

        val maxW = remember(audit) { (audit.maxOfOrNull { it.bounds.right } ?: 1080).coerceAtLeast(1) }
        val maxH = remember(audit) { (audit.maxOfOrNull { it.bounds.bottom } ?: 2200).coerceAtLeast(1) }

        val drawableEntries = remember(audit, showDropped, maxW, maxH) {
            audit
                .filter { item ->
                    !item.bounds.isEmpty &&
                        (showDropped || item.outcome != Outcome.DROPPED) &&
                        // Skip full-screen root wrappers that cover the entire viewport
                        !(item.bounds.width >= maxW * 0.95 && item.bounds.height >= maxH * 0.85)
                }
                // Draw larger containers behind smaller foreground buttons
                .sortedByDescending { it.bounds.width.toLong() * it.bounds.height.toLong() }
        }

        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = blurMasked,
                    onClick = { blurMasked = !blurMasked },
                    label = { Text(stringResource(R.string.sends_layout_blur)) },
                )
                FilterChip(
                    selected = showDropped,
                    onClick = { showDropped = !showDropped },
                    label = { Text(stringResource(R.string.sends_layout_dropped)) },
                )
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                val scale = minOf(
                    constraints.maxWidth.toFloat() / maxW.toFloat(),
                    constraints.maxHeight.toFloat() / maxH.toFloat(),
                )
                val frameW = (maxW * scale).roundToInt()
                val frameH = (maxH * scale).roundToInt()
                val density = androidx.compose.ui.platform.LocalDensity.current

                Box(
                    modifier = Modifier
                        .size(
                            width = with(density) { frameW.toDp() },
                            height = with(density) { frameH.toDp() },
                        )
                        .background(Color.White, RoundedCornerShape(20.dp))
                        .border(3.dp, Color(0xFF2B2B2B), RoundedCornerShape(20.dp)),
                ) {
                    drawableEntries.forEach { item ->
                        val x = (item.bounds.left * scale).roundToInt()
                        val y = (item.bounds.top * scale).roundToInt()
                        val w = (item.bounds.width * scale).roundToInt().coerceAtLeast(10)
                        val h = (item.bounds.height * scale).roundToInt().coerceAtLeast(10)
                        val isSelected = selected?.elementId == item.elementId

                        val bg = when (item.outcome) {
                            Outcome.KEPT -> Color(0xFFF1F8E9)
                            Outcome.MASKED -> if (blurMasked) Color(0xFFFFF3CD) else Color(0xFFFFF8E1)
                            Outcome.DROPPED -> Color(0x0D000000)
                        }
                        val borderCol = when {
                            isSelected -> Color(0xFF111111)
                            item.outcome == Outcome.KEPT -> Color(0xFF81C784)
                            item.outcome == Outcome.MASKED -> Color(0xFFE0B800)
                            else -> Color(0x33000000)
                        }

                        Box(
                            modifier = Modifier
                                .offset { IntOffset(x, y) }
                                .size(
                                    width = with(density) { w.toDp() },
                                    height = with(density) { h.toDp() },
                                )
                                .background(bg, RoundedCornerShape(6.dp))
                                .border(if (isSelected) 2.dp else 1.dp, borderCol, RoundedCornerShape(6.dp))
                                .clickable { selected = item }
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (h >= 22) {
                                if (item.outcome == Outcome.MASKED && blurMasked) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(10.dp)
                                                .padding(end = 6.dp)
                                                .background(Color(0xFFD9C27A), RoundedCornerShape(5.dp)),
                                        )
                                        Text(
                                            text = item.sentLabel.orEmpty(),
                                            fontSize = 9.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = Color(0xFF6B5300),
                                            maxLines = 1,
                                        )
                                    }
                                } else if (item.outcome != Outcome.DROPPED) {
                                    val labelText = if (item.outcome == Outcome.MASKED) {
                                        item.rawText ?: item.rawDesc ?: item.sentLabel.orEmpty()
                                    } else {
                                        item.sentLabel.orEmpty()
                                    }
                                    if (labelText.isNotEmpty()) {
                                        Text(
                                            text = labelText,
                                            fontSize = 10.sp,
                                            lineHeight = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = Color(0xFF1A1A1A),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            selected?.let { item ->
                val raw = item.rawText?.takeIf { it.isNotBlank() } ?: item.rawDesc?.takeIf { it.isNotBlank() } ?: "(empty)"
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    tonalElevation = 2.dp,
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "#${item.elementId} · ${item.role} · ${item.outcome.name}" +
                                (item.rules.takeIf { it.isNotEmpty() }?.joinToString(", ", " [", "]") { it.id } ?: ""),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "$raw → ${item.sentLabel ?: "dropped"}",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        if (pkg.isBlank()) return pkg
        return try {
            val info = packageManager.getApplicationInfo(pkg, PackageManager.GET_META_DATA)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg
        }
    }
}
