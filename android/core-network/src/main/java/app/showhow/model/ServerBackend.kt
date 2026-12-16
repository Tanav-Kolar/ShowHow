package app.showhow.model

import app.showhow.net.Egress
import app.showhow.net.IntentRequest
import app.showhow.net.StepRequest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

class ServerBackend(
    private val provider: String? = null,
    private val providerTimeoutMs: Long? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ModelBackend {

    override val id: String = if (provider.isNullOrBlank()) "server:auto" else "server:$provider"

    override val intentTimeoutMs: Long = (providerTimeoutMs?.plus(1_000L)) ?: 8_000L
    override val stepTimeoutMs: Long = (providerTimeoutMs?.plus(1_000L)) ?: 9_000L

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun intent(req: IntentRequest): BackendResult<IntentOut> = withContext(ioDispatcher) {
        val env = Egress.sendIntent(req = req, provider = provider, timeoutMs = intentTimeoutMs.toInt())
        if (env.error != null || env.result == null) {
            return@withContext BackendResult.Err(
                error = env.error ?: "invalid",
                provider = env.provider,
                latencyMs = env.latencyMs,
            )
        }
        try {
            val parsed = json.decodeFromString(IntentOut.serializer(), env.result.toString())
            BackendResult.Ok(
                value = parsed,
                provider = env.provider,
                model = env.model,
                latencyMs = env.latencyMs,
            )
        } catch (_: Exception) {
            BackendResult.Err(error = "invalid", provider = env.provider, latencyMs = env.latencyMs)
        }
    }

    override suspend fun step(req: StepRequest): BackendResult<StepOut> = withContext(ioDispatcher) {
        val env = Egress.sendStep(req = req, provider = provider, timeoutMs = stepTimeoutMs.toInt())
        if (env.error != null || env.result == null) {
            return@withContext BackendResult.Err(
                error = env.error ?: "invalid",
                provider = env.provider,
                latencyMs = env.latencyMs,
            )
        }
        try {
            val parsed = json.decodeFromString(StepOut.serializer(), env.result.toString())
            BackendResult.Ok(
                value = parsed,
                provider = env.provider,
                model = env.model,
                latencyMs = env.latencyMs,
            )
        } catch (_: Exception) {
            BackendResult.Err(error = "invalid", provider = env.provider, latencyMs = env.latencyMs)
        }
    }
}
