package com.tienda.shared

import com.tienda.shared.sesion.AlmacenSesion
import com.tienda.shared.sesion.SesionGuardada
import com.tienda.shared.sesion.codificarSesion
import com.tienda.shared.sesion.decodificarSesion
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

/**
 * Sesión en escritorio: archivo legible solo por el usuario del sistema (permisos 600 en
 * Linux/macOS; en Windows, ACL del usuario). OJO: no es un llavero del sistema
 * (DPAPI/Keychain). Es el límite actual de esta plataforma y queda documentado.
 * El token caduca según el servidor (JWT_MINUTOS, 60 por defecto).
 */
class AlmacenSesionEscritorio(private val archivo: File) : AlmacenSesion {

    override suspend fun guardar(sesion: SesionGuardada) {
        archivo.parentFile?.mkdirs()
        archivo.writeText(codificarSesion(sesion))
        restringir()
    }

    override suspend fun leer(): SesionGuardada? =
        if (archivo.exists()) decodificarSesion(archivo.readText()) else null

    override suspend fun borrar() {
        if (archivo.exists()) archivo.delete()
    }

    private fun restringir() {
        runCatching {
            Files.setPosixFilePermissions(archivo.toPath(), setOf(
                PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
        }.getOrElse {
            // Sistemas sin permisos POSIX (Windows): solo lectura/escritura para el dueño.
            archivo.setReadable(false, false); archivo.setReadable(true, true)
            archivo.setWritable(false, false); archivo.setWritable(true, true)
        }
    }
}
