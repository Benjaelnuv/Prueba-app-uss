package com.tienda.shared.sync

/** Quién está operando: el local y el usuario de la sesión activa. Ancla cada operación de la cola. */
data class Identidad(val localId: String, val usuarioId: String)
