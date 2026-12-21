package com.velvet.app.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Live connectivity state for the offline bar and back-online floater.
 * Wraps ConnectivityManager's default-network callback. MainActivity owns start/stop.
 */
class ConnectivityMonitor(context: Context) {
    var isOnline by mutableStateOf(hasInternet(context))
        private set

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    // Track the current default network by identity. Re-querying getActiveNetwork()
    // inside onLost can return the just-lost network from the app-side cache and
    // leave the state stuck at online (found in M5 phone verification, dumpsys
    // showed "Active default network: none" while the app still thought online).
    private var activeNetwork: Network? = connectivityManager.activeNetwork

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            activeNetwork = network
            val caps = connectivityManager.getNetworkCapabilities(network)
            isOnline = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (network == activeNetwork) {
                isOnline = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        }

        override fun onLost(network: Network) {
            if (network == activeNetwork) {
                activeNetwork = null
                isOnline = false
            }
        }

        override fun onUnavailable() {
            activeNetwork = null
            isOnline = false
        }
    }

    fun start() {
        try {
            connectivityManager.registerDefaultNetworkCallback(callback)
        } catch (e: Exception) {
            // Already registered or unavailable: keep the initial snapshot value.
        }
    }

    fun stop() {
        try {
            connectivityManager.unregisterNetworkCallback(callback)
        } catch (e: Exception) {
            // Not registered: nothing to do.
        }
    }

    companion object {
        private fun hasInternet(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            return hasInternet(cm)
        }

        private fun hasInternet(cm: ConnectivityManager): Boolean {
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }
}
