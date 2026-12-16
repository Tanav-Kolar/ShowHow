package app.showhow.model

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.showhow.net.Egress
import app.showhow.net.ProviderInfo

/**
 * In-memory model backend selection and provider cache. Resets to Auto on app restart.
 */
object ModelRegistry {
    const val AUTO_ID = "server:auto"

    var selectedId by mutableStateOf(AUTO_ID)
        private set

    var serverProviders by mutableStateOf<List<ProviderInfo>>(emptyList())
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
        val fetched = Egress.fetchProviders()?.providers.orEmpty()
        serverProviders = fetched
        return fetched
    }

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
