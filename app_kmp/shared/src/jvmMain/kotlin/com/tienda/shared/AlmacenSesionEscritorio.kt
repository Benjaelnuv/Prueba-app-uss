package com.tienda.shared

import com.sun.jna.platform.win32.Crypt32Util
import com.tienda.shared.sesion.AlmacenSesion
import com.tienda.shared.sesion.SesionGuardada
import com.tienda.shared.sesion.codificarSesion
import com.tienda.shared.sesion.decodificarSesion
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.util.Base64

/**
 * Sesión en escritorio.
 * - Windows: el contenido se cifra con DPAPI (CryptProtectData). Solo el mismo usuario de Windows
 *   en este mismo equipo puede descifrarlo. El archivo no contiene texto legible.
 * - Linux/macOS: archivo legible solo por el usuario (permisos 600). No hay DPAPI: queda el respaldo por
 *   permisos (Keychain en macOS queda como mejora pendiente).
 * El token caduca según el servidor (JWT_MINUTOS).
 */
class AlmacenSesionEscritorio(private val archivo: File) : AlmacenSesion {

    private val esWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    override suspend fun guardar(sesion: SesionGuardada) {
        archivo.parentFile?.mkdirs()
        val texto = codificarSesion(sesion)
        if (esWindows) {
            val cifrado = Crypt32Util.cryptProtectData(texto.toByteArray(Charsets.UTF_8))
            archivo.writeText(Base64.getEncoder().encodeToString(cifrado))
        } else {
            archivo.writeText(texto)
        }
        restringirPermisos()
    }

    override suspend fun leer(): SesionGuardada? {
        if (!archivo.exists()) return null
        return runCatching {
            val contenido = archivo.readText()
            val texto = if (esWindows) {
                String(Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(contenido.trim())), Charsets.UTF_8)
            } else contenido
            decodificarSesion(texto)
        }.getOrNull()   // otro usuario de Windows o archivo dañado: no se restaura, sin error
    }

    override suspend fun borrar() {
        if (archivo.exists()) archivo.delete()
    }

    /** Lo que guarda este almacenamiento tal como está en disco (para pruebas y diagnóstico). */
    fun contenidoEnDisco(): String? = if (archivo.exists()) archivo.readText() else null

    val usaDpapi: Boolean get() = esWindows

    private fun restringirPermisos() {
        runCatching {
            Files.setPosixFilePermissions(archivo.toPath(), setOf(
                PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
        }.getOrElse {
            archivo.setReadable(false, false); archivo.setReadable(true, true)
            archivo.setWritable(false, false); archivo.setWritable(true, true)
        }
    }
}
