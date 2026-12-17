// Portions translated from the Muse Gadget SDK (linux/src/musegadget/server_hosts.py and ble_setup.py,
// commit 6a1630e), Copyright (c) Meta Platforms, Inc. and affiliates. Licensed under the Apache License, Version 2.0.
// Modified for MuseDive for Android. See NOTICE and THIRD_PARTY_NOTICES.md.
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.muse

/**
 * The BLE setup service and the Muse servers, as the SDK defines them. These are the protocol's own public server
 * list (a pairing may only point at one of them), not deployment configuration.
 */
object MuseBleConstants {
    const val SERVICE_UUID = "7fdd3d1c-38ea-46cf-8b46-314ecf5f240c"
    const val RX_UUID = "4d593029-28a2-4a6e-a1f0-3c2d5e8f9b01"
    const val TX_UUID = "d75dc4ca-7b2b-4e9c-8f0a-1d2e3f4a5b6c"
    const val DEFAULT_API_BASE = "https://api.muse.ai"
    const val DEFAULT_NOISE_HOST = "hatch.metaaivm.com"
    val ALLOWED_API_URLS: Set<String> = setOf("https://api.muse.ai", "https://hatch-api.meta.ai")
    val ALLOWED_NOISE_HOSTS: Set<String> = setOf("hatch.metaaivm.com")
}

object MuseServerHosts {
    /** Empty means "use the default", which is allowed. */
    fun apiAllowed(url: String?): Boolean = url.isNullOrEmpty() || url in MuseBleConstants.ALLOWED_API_URLS

    fun noiseAllowed(host: String?): Boolean = host.isNullOrEmpty() || host in MuseBleConstants.ALLOWED_NOISE_HOSTS

    /** The REST root without a trailing slash; a host outside the list falls back to the default. */
    fun apiRoot(apiUrlV2: String?): String {
        val chosen = if (apiAllowed(apiUrlV2)) apiUrlV2.orEmpty() else ""
        val base = chosen.ifEmpty { MuseBleConstants.DEFAULT_API_BASE }
        return base.removeSuffix("/")
    }

    fun noiseHost(saved: String?): String =
        if (saved.isNullOrEmpty() || !noiseAllowed(saved)) MuseBleConstants.DEFAULT_NOISE_HOST else saved
}
