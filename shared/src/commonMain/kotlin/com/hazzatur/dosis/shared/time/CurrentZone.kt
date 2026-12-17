package com.hazzatur.dosis.shared.time

/**
 * The device's IANA zone id, safe to persist and sync. Never `"SYSTEM"` (kotlinx-datetime's placeholder on
 * JS/Wasm, which a phone can't parse). [isFallback] is true when the platform gave no usable id and `UTC` was used.
 */
data class CurrentZone(val id: String, val isFallback: Boolean)

expect fun currentZone(): CurrentZone
