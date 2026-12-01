package com.tienda.shared.sync

import com.tienda.shared.sesion.SesionGuardada
import com.tienda.shared.sesion.codificarSesion
import com.tienda.shared.sesion.decodificarSesion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TiempoYSesionTest {

    @Test
    fun isoUtcConvierteEpochAFechaHoraCorrecta() {
        assertEquals("1970-01-01T00:00:00Z", isoUtc(0L))
        assertEquals("2024-02-29T23:59:59Z", isoUtc(1709251199000L))   // último segundo del 29-feb-2024
        assertEquals("2024-12-01T00:00:00Z", isoUtc(1733011200000L))
        assertEquals("2000-03-01T00:00:00Z", isoUtc(951868800000L))    // año 2000 (bisiesto)
    }

    @Test
    fun sesionGuardadaHaceIdaYVuelta() {
        val original = SesionGuardada("http://10.0.0.5:8000", "dueno@x.cl", "tok=en\\con\nsaltos",
            "dueno", "abc-123", "usr-9", "2030-01-01T00:00:00+00:00")
        assertEquals(original, decodificarSesion(codificarSesion(original)))
    }

    @Test
    fun sesionIncompletaNoSeRestaura() {
        assertNull(decodificarSesion("url=http://x\nemail=a@b.cl"))   // sin token
        assertNull(decodificarSesion(""))
        assertNull(decodificarSesion("url=http://x\ntoken=t\nlocal=L1"))   // sin usuario: no se restaura
    }
}
