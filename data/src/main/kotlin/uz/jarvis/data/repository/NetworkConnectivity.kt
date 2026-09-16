package uz.jarvis.data.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import uz.jarvis.core.ai.Connectivity

/**
 * Real connectivity check, so offline mode is entered on facts rather than on a
 * failed request (README §35).
 */
class NetworkConnectivity(private val context: Context) : Connectivity {

    override fun isOnline(): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
