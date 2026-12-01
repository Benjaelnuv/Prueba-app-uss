package com.tienda.shared.sesion

/** Acceso público al codec para los almacenes por plataforma. */
fun codificarSesion(s: SesionGuardada): String = CodecSesion.codificar(s)
fun decodificarSesion(texto: String): SesionGuardada? = CodecSesion.decodificar(texto)
