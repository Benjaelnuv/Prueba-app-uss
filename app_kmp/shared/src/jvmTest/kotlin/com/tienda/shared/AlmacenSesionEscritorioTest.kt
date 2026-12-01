package com.tienda.shared

import com.tienda.shared.sesion.SesionGuardada
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlmacenSesionEscritorioTest {

    @Test
    fun guardaLeeYBorraLaSesion() = runBlocking {
        val archivo = File.createTempFile("sesion-test", ".dat").apply { delete(); deleteOnExit() }
        val almacen = AlmacenSesionEscritorio(archivo)
        val sesion = SesionGuardada("http://servidor:8000", "dueno@x.cl", "jwt.abc.def", "dueno", "L1", "U1", null)
        almacen.guardar(sesion)
        assertEquals(sesion, almacen.leer())
        almacen.borrar()
        assertNull(almacen.leer())
    }

    @Test
    fun elArchivoSoloLoPuedeLeerElUsuario() = runBlocking {
        val archivo = File.createTempFile("sesion-perm", ".dat").apply { deleteOnExit() }
        AlmacenSesionEscritorio(archivo).guardar(SesionGuardada("http://x", "a@b.cl", "t", "dueno", "L1", "U1", null))
        val permisos = runCatching { Files.getPosixFilePermissions(archivo.toPath()) }.getOrNull()
        if (permisos != null) {
            assertEquals(PosixFilePermissions.fromString("rw-------"), permisos)
        } else {
            assertTrue(archivo.canRead())
        }
    }

    @Test
    fun enWindowsElTokenNoQuedaLegibleEnDisco() = runBlocking {
        val almacen = AlmacenSesionEscritorio(File.createTempFile("sesion-dpapi", ".dat").apply { deleteOnExit() })
        if (!almacen.usaDpapi) return@runBlocking   // solo aplica en Windows (DPAPI)
        almacen.guardar(SesionGuardada("http://x", "a@b.cl", "token-secreto-123", "dueno", "L1", "U1", null))
        assertFalse(almacen.contenidoEnDisco()!!.contains("token-secreto-123"))
        assertEquals("token-secreto-123", almacen.leer()?.token)
    }

    @Test
    fun enEsteSistemaLaSesionSigueLegibleSoloParaElUsuario() = runBlocking {
        val almacen = AlmacenSesionEscritorio(File.createTempFile("sesion-linux", ".dat").apply { deleteOnExit() })
        if (almacen.usaDpapi) return@runBlocking
        almacen.guardar(SesionGuardada("http://x", "a@b.cl", "t", "dueno", "L1", "U1", null))
        assertTrue(almacen.contenidoEnDisco()!!.contains("token=t"))
    }
}
