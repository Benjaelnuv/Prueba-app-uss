package com.tienda.shared.sync

import kotlin.math.min
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** UUID v4 generado en el dispositivo. Se persiste junto a la operación antes de enviarla. */
@OptIn(ExperimentalUuidApi::class)
fun nuevoClientUuid(): String = Uuid.random().toString()

/**
 * Espera antes del siguiente intento tras `fallos` fallos seguidos de red:
 * 5 s, 10 s, 20 s, 40 s y tope de 60 s. Sin fallos, se revisa cada 10 s.
 */
fun esperaTrasFallos(fallos: Int): Long {
    if (fallos <= 0) return 10_000L
    val exponente = min(fallos - 1, 4)
    return min(60_000L, 5_000L shl exponente)
}

/** True si el servidor marcó la respuesta como duplicada (reintento ya aplicado). */
fun esDuplicada(cuerpo: String): Boolean =
    Regex("\"duplicad[ao]\"\\s*:\\s*true").containsMatchIn(cuerpo)
