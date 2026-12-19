package app.showhow.model

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.showhow.AppLang
import app.showhow.net.Egress
import app.showhow.net.ProviderInfo
import app.showhow.net.VoiceProviderInfo

/**
 * In-memory model backend selection and provider cache. Resets to Auto on app restart.
 */
object ModelRegistry {
    const val AUTO_ID = "server:auto"

    var selectedId by mutableStateOf(AUTO_ID)
        private set

    var serverProviders by mutableStateOf<List<ProviderInfo>>(emptyList())
        private set

    var serverSttProviders by mutableStateOf<List<VoiceProviderInfo>>(emptyList())
        private set

    var serverTtsProviders by mutableStateOf<List<VoiceProviderInfo>>(emptyList())
        private set

    @Volatile
    private var onDeviceBackend: OnDeviceBackend = OnDeviceBackend()

    fun init(context: Context) {
        onDeviceBackend = OnDeviceBackend.fromContext(context.applicationContext)
    }

    fun select(id: String) {
        selectedId = id
    }

    fun onDeviceAvailable(): Boolean = onDeviceBackend.isAvailable

    fun onDeviceUnavailableReason(): String = onDeviceBackend.unavailableReason

    /** Blocking network refresh — call from Dispatchers.IO. */
    fun refreshProviders(): List<ProviderInfo> {
        val resp = Egress.fetchProviders()
        val fetched = resp?.providers.orEmpty()
        serverProviders = fetched
        serverSttProviders = resp?.stt.orEmpty()
        serverTtsProviders = resp?.tts.orEmpty()
        return fetched
    }

    /**
     * Strictly server-driven language list derived from connected LLM providers' `languages`.
     * Falls back to bundled [AppLang.entries] when the server hasn't been reached yet or declares none.
     */
    fun availableLanguages(): List<AppLang> {
        val declared = serverProviders
            .flatMap { it.languages }
            .mapNotNull { AppLang.fromCode(it) }
            .distinct()
        return declared.ifEmpty { AppLang.entries }
    }

    fun serverSupportsTts(lang: AppLang): Boolean =
        serverTtsProviders.any { it.languages.isEmpty() || it.languages.any { code -> AppLang.fromCode(code) == lang } }

    fun serverSupportsStt(lang: AppLang): Boolean =
        serverSttProviders.any { it.languages.isEmpty() || it.languages.any { code -> AppLang.fromCode(code) == lang } }

    /** Builds the fallback chain: selected -> server:auto -> on-device (if available). */
    fun buildChain(): List<ModelBackend> {
        val chain = mutableListOf<ModelBackend>()
        val selected = backendForId(selectedId)
        if (selected != null) chain.add(selected)
        chain.add(ServerBackend(provider = null))
        if (onDeviceBackend.isAvailable) {
            chain.add(onDeviceBackend)
        }
        return chain
    }

    private fun backendForId(id: String): ModelBackend? = when {
        id == AUTO_ID -> ServerBackend(provider = null)
        id == OnDeviceBackend.ID -> if (onDeviceBackend.isAvailable) onDeviceBackend else null
        id.startsWith("server:") -> {
            val name = id.removePrefix("server:")
            val timeoutMs = serverProviders.firstOrNull { it.name == name }?.timeoutS?.times(1000)?.toLong()
            ServerBackend(provider = name, providerTimeoutMs = timeoutMs)
        }
        else -> null
    }

    fun newResilient(): Resilient = Resilient(chainProvider = ::buildChain)
}
