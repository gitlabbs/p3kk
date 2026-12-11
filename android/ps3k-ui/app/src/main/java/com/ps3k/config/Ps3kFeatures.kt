package com.ps3k.config

/**
 * Switches for whole features, in one place.
 *
 * [RPCN] — the real RPCN online service (the community replacement for PSN). It stays compiled
 * into the core, but while this is false the app never lets the core connect to it: the PSN status
 * written to the core is at most "Simulated". Set it to true to give RPCN back; the Network
 * settings screen would need to come back with it. It stays off.
 */
object Ps3kFeatures {
    const val RPCN = false
}
