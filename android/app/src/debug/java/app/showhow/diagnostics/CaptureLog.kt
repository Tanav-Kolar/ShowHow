package app.showhow

import android.os.Build
import android.util.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream

@Serializable
data class CaptureMeta(
    val goal: String,
    val deviceModel: String,
    val androidVersion: String,
    val appVersion: String,
    val startedAtMs: Long,
)

@Serializable
data class CaptureEnvelope<T>(
    val type: String,
    val data: T,
)

/**
 * Debug-only trajectory capture to logcat (`SHOWHOW_CAPTURE`).
 * Writes nothing to disk; gated behind [BuildConfig.DEBUG] and R8 log stripping.
 */
object CaptureLog {
    const val TAG = "SHOWHOW_CAPTURE"
    const val MAX_CHUNK_CHARS = 3000

    private val json = Json { encodeDefaults = true }

    private var activeTrajectoryId: String? = null
    private var seq = 0

    fun start(goal: String) {
        if (!BuildConfig.DEBUG) return
        val id = System.currentTimeMillis().toString(36)
        activeTrajectoryId = id
        seq = 0
        val meta = CaptureMeta(
            goal = goal.trim(),
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            androidVersion = Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT.toString(),
            appVersion = BuildConfig.VERSION_NAME,
            startedAtMs = System.currentTimeMillis(),
        )
        emit(
            json.encodeToString(
                CaptureEnvelope.serializer(CaptureMeta.serializer()),
                CaptureEnvelope(type = "meta", data = meta),
            ),
        )
    }

    fun stop() {
        activeTrajectoryId = null
        seq = 0
    }

    fun recordScreen(snapshot: ScreenSnapshot) {
        if (!BuildConfig.DEBUG || activeTrajectoryId == null) return
        emit(
            json.encodeToString(
                CaptureEnvelope.serializer(ScreenSnapshot.serializer()),
                CaptureEnvelope(type = "screen", data = snapshot),
            ),
        )
    }

    fun recordClick(interaction: UiInteraction) {
        if (!BuildConfig.DEBUG || activeTrajectoryId == null) return
        emit(
            json.encodeToString(
                CaptureEnvelope.serializer(UiInteraction.serializer()),
                CaptureEnvelope(type = "click", data = interaction),
            ),
        )
    }

    private fun emit(rawJson: String) {
        val id = activeTrajectoryId ?: return
        seq++
        for (line in encodeRecordChunks(id, seq, rawJson)) {
            Log.d(TAG, line)
        }
    }

    internal fun encodeRecordChunks(
        trajectoryId: String,
        recordSeq: Int,
        rawJson: String,
        maxChunkChars: Int = MAX_CHUNK_CHARS,
    ): List<String> {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(rawJson.toByteArray(Charsets.UTF_8)) }
        val encoded = Base64.getEncoder().encodeToString(baos.toByteArray())
        val chunks = encoded.chunked(maxChunkChars).ifEmpty { listOf("") }
        val total = chunks.size
        return chunks.mapIndexed { idx, chunk ->
            "CAP $trajectoryId $recordSeq ${idx + 1}/$total $chunk"
        }
    }
}
