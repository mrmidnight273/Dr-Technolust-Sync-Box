package com.drtech.ledsync

import com.drtech.tuya.DiscoveredDevice
import com.drtech.tuya.TuyaDiscovery
import com.drtech.tuya.TuyaLanClient

/** The saved box's new address, or null when it was not heard or has not moved. */
internal fun movedAddress(deviceId: String, currentHost: String, heard: List<DiscoveredDevice>): String? =
    heard.firstOrNull { it.deviceId == deviceId }?.ip?.takeIf { it != currentHost && isLocalNetworkAddress(it) }

/** Finds the saved box again after the router gives it a different address. */
object BoxLocator {
    /**
     * Blocking; call from an IO thread. Announcements are unauthenticated, so the new address is
     * saved only after the device there proves it holds the same local key.
     */
    fun relocate(config: LocalDeviceConfig): LocalDeviceConfig? {
        val host = movedAddress(config.deviceId, config.host, TuyaDiscovery.scan()) ?: return null
        TuyaLanClient(host, config.deviceId, config.localKey).use { it.connect() }
        return LocalDeviceConfig(host, config.deviceId, config.localKey)
            .takeIf { LedSyncApplication.configStore().updateHost(config.deviceId, host) }
    }
}
