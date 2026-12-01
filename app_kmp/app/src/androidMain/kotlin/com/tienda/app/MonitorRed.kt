package com.tienda.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

/**
 * Escucha al sistema operativo: cuando vuelve una red con acceso a Internet, avisa.
 * Complementa el reintento periódico: en zonas rurales con señal intermitente
 * la sincronización arranca apenas hay conexión, no al siguiente ciclo.
 */
class MonitorRed(
    contexto: Context,
    private val alRecuperarRed: () -> Unit,
) {
    private val conectividad = contexto.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var registrado = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capacidades: NetworkCapabilities) {
            // Solo cuando la red tiene Internet verificado, no cuando solo tiene señal.
            if (capacidades.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capacidades.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                alRecuperarRed()
            }
        }
    }

    fun iniciar() {
        if (registrado) return
        val peticion = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        conectividad.registerNetworkCallback(peticion, callback)
        registrado = true
    }

    fun detener() {
        if (!registrado) return
        runCatching { conectividad.unregisterNetworkCallback(callback) }
        registrado = false
    }
}
