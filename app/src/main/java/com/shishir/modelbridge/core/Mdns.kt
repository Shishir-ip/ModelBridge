package com.shishir.modelbridge.core

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

/** Advertises the hub on the LAN as _modelbridge._tcp so tools can discover the phone. */
object Mdns {
    private var listener: NsdManager.RegistrationListener? = null

    fun register(context: Context, port: Int) {
        unregister(context)
        runCatching {
            val info = NsdServiceInfo().apply {
                serviceName = "ModelBridge-" + android.os.Build.MODEL.take(12)
                serviceType = "_modelbridge._tcp."
                setPort(port)
            }
            val nm = context.getSystemService(Context.NSD_SERVICE) as NsdManager
            val l = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {}
                override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {}
                override fun onServiceUnregistered(info: NsdServiceInfo) {}
                override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) {}
            }
            listener = l
            nm.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
        }
    }

    fun unregister(context: Context) {
        listener?.let { l ->
            runCatching {
                (context.getSystemService(Context.NSD_SERVICE) as NsdManager).unregisterService(l)
            }
            listener = null
        }
    }
}