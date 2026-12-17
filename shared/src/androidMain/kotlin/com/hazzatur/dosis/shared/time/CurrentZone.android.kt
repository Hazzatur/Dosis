package com.hazzatur.dosis.shared.time

import kotlinx.datetime.TimeZone

actual fun currentZone(): CurrentZone {
    val id = TimeZone.currentSystemDefault().id
    return if (id.isBlank() || id == "SYSTEM") CurrentZone("UTC", true) else CurrentZone(id, false)
}
