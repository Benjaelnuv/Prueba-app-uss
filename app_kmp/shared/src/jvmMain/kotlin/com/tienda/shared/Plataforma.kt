package com.tienda.shared.sync

actual fun ahoraEpochMs(): Long = System.currentTimeMillis()

actual fun desplazamientoLocalMinutos(): Int =
    java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
