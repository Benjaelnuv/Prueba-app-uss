package com.tienda.shared

/** Feedback único para la UI tras una acción: éxito, encolado offline, conflicto 409 o rechazo. */
sealed interface ResultadoAccion {
    val texto: String

    data class Sincronizada(override val texto: String) : ResultadoAccion
    data class Pendiente(override val texto: String) : ResultadoAccion
    data class Conflicto(override val texto: String) : ResultadoAccion
    data class Rechazada(override val texto: String) : ResultadoAccion
}
