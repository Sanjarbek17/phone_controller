package com.example.controller_phone

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log

/**
 * Advertises this device on the local network via NSD (mDNS/DNS-SD) so the viewer app can
 * auto-discover it. Service type is [SERVICE_TYPE]; the instance name carries the device model.
 */
class HostNsdHelper(private val context: Context) {

    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null

    fun register(port: Int, deviceName: String) {
        unregister()
        val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: run {
            Log.e(TAG, "NSD service unavailable")
            return
        }
        nsdManager = manager

        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "PhoneController-$deviceName"
            serviceType = SERVICE_TYPE
            setPort(port)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                setAttribute("model", deviceName)
            }
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                Log.d(TAG, "NSD registered: ${info.serviceName}")
            }
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.e(TAG, "NSD registration failed: $errorCode")
            }
            override fun onServiceUnregistered(info: NsdServiceInfo) {
                Log.d(TAG, "NSD unregistered")
            }
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.e(TAG, "NSD unregistration failed: $errorCode")
            }
        }
        registrationListener = listener
        try {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.e(TAG, "registerService failed: ${e.message}")
        }
    }

    fun unregister() {
        val manager = nsdManager
        val listener = registrationListener
        if (manager != null && listener != null) {
            try { manager.unregisterService(listener) } catch (_: Exception) {}
        }
        registrationListener = null
    }

    companion object {
        private const val TAG = "HostNsdHelper"
        const val SERVICE_TYPE = "_pcstream._tcp."
    }
}
