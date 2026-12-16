package app.showhow.model

import android.content.Context
import app.showhow.net.IntentRequest
import app.showhow.net.StepRequest
import java.io.File

/**
 * On-device LiteRT-LM Gemma backend (experimental / not enabled yet).
 *
 * Looks for developer-pushed model files under `/sdcard/Android/data/app.showhow/files/models/`.
 * Never bundles a model in the APK and writes nothing to disk.
 */
class OnDeviceBackend(
    private val modelsDir: File? = null,
) : ModelBackend {
    override val id: String = ID

    val isAvailable: Boolean
        get() = false // Part B: wired once LiteRT-LM artifact & Pixel 9a model are verified.

    val unavailableReason: String
        get() {
            val dir = modelsDir
            val hasModelFile = dir?.listFiles()?.any { it.isFile && (it.name.endsWith(".task") || it.name.endsWith(".litertlm")) } == true
            return if (!hasModelFile) {
                "No model file in files/models/ (push via adb)"
            } else {
                "LiteRT-LM runtime not enabled yet (Part B)"
            }
        }

    override suspend fun intent(req: IntentRequest): BackendResult<IntentOut> =
        BackendResult.Err(error = "no_provider", provider = id)

    override suspend fun step(req: StepRequest): BackendResult<StepOut> =
        BackendResult.Err(error = "no_provider", provider = id)

    companion object {
        const val ID = "ondevice:gemma"

        fun fromContext(context: Context): OnDeviceBackend =
            OnDeviceBackend(context.getExternalFilesDir("models"))
    }
}
