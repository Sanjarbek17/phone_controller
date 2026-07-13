package com.example.screen_controller

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log

/**
 * Discovers host devices advertising [SERVICE_TYPE] on the LAN and resolves them to
 * `{name, host, port}`, delivered via [onHostFound].
 */
class ViewerNsdHelper(context: Context) {

    private val nsdManager =
        context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    var onHostFound: ((name: String, host: String, port: Int) -> Unit)? = null

    fun startDiscovery() {
        val manager = nsdManager ?: run {
            Log.e(TAG, "NSD unavailable")
            return
        }
        stopDiscovery()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                Log.d(TAG, "discovery started")
            }
            override fun onServiceFound(service: NsdServiceInfo) {
                Log.d(TAG, "found ${service.serviceName}")
                resolve(manager, service)
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                Log.d(TAG, "lost ${service.serviceName}")
            }
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.e(TAG, "start discovery failed: $errorCode")
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.e(TAG, "stop discovery failed: $errorCode")
            }
        }
        discoveryListener = listener
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.e(TAG, "discoverServices failed: ${e.message}")
        }
    }

    private fun resolve(manager: NsdManager, service: NsdServiceInfo) {
        try {
            manager.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.e(TAG, "resolve failed: $errorCode")
                }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.host?.hostAddress ?: return
                    onHostFound?.invoke(serviceInfo.serviceName, host, serviceInfo.port)
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "resolveService failed: ${e.message}")
        }
    }

    fun stopDiscovery() {
        val manager = nsdManager
        val listener = discoveryListener
        if (manager != null && listener != null) {
            try { manager.stopServiceDiscovery(listener) } catch (_: Exception) {}
        }
        discoveryListener = null
    }

    companion object {
        private const val TAG = "ViewerNsdHelper"
        const val SERVICE_TYPE = "_pcstream._tcp."
    }
}
