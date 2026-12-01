package com.tienda.shared.red

import com.tienda.shared.dominio.Dinero
import com.tienda.shared.dominio.aResumen
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Respuestas reales del backend (Fase 2 y ajustes): el parseo debe coincidir campo por campo. */
class ContratosTest {
    private val json = Json { ignoreUnknownKeys = true }

    private val metricasReal = """
    {"periodo":"mes","zona_horaria":"America/Santiago","referencia":"2026-11-15","en_curso":false,
     "actual":{"inicio":"2026-11-01T03:00:00+00:00","corte":"2026-12-01T03:00:00+00:00","fin":"2026-12-01T03:00:00+00:00"},
     "anterior":{"inicio":"2026-10-01T03:00:00+00:00","corte":"2026-11-01T03:00:00+00:00"},
     "metricas":{"n_ventas":712,"ingresos":"6080950.00","cobrado":"5732750.00","fiado_generado":"696150.00",
                 "cartera_pendiente":"524700.00","costo_insumos":"1794867.80","costo_mermas":"33715.00",
                 "costos":"1828582.80","ganancia_neta":"4252367.20","margen_pct":69.9,"ticket_promedio":"8540.66"},
     "metricas_anterior":{"n_ventas":747,"ingresos":"6370000.00","cobrado":"6000000.00","fiado_generado":"400000.00",
                 "cartera_pendiente":"500000.00","costo_insumos":"1900000.00","costo_mermas":"0.00",
                 "costos":"1900000.00","ganancia_neta":"4470000.00","margen_pct":70.2,"ticket_promedio":"8525.00"},
     "variacion_pct":{"ingresos":-4.5},
     "ranking_rentabilidad":[{"almuerzo_id":1,"nombre":"Pollo asado con arroz","porciones":200,
        "ingresos":"900000.00","costo":"200000.00","ganancia":"700000.00","margen_pct":77.8,"beneficio_costo":4.5}]}
    """.trimIndent()

    @Test
    fun metricasSeConvierteEnDineroExacto() {
        val r = json.decodeFromString(MetricasRespuesta.serializer(), metricasReal).aResumen()
        assertEquals(Dinero.parse("6080950.00"), r.ingresos)
        assertEquals(Dinero.parse("696150.00"), r.fiadoGenerado)
        assertEquals(Dinero.parse("524700.00"), r.carteraPendiente)
        assertEquals(Dinero.parse("1828582.80"), r.costos)
        assertEquals(Dinero.parse("4252367.20"), r.gananciaNeta)
        assertEquals("\$6.080.950", r.ingresos.formatoClp())
        assertEquals(69.9, r.margenPct)
        assertEquals("Pollo asado con arroz", r.ranking.first().nombre)
        assertEquals(Dinero.parse("700000.00"), r.ranking.first().ganancia)
    }

    @Test
    fun ventaRespuestaDuplicadaSeLee() {
        val v = json.decodeFromString(VentaRespuesta.serializer(),
            """{"id":42,"total":"5000.00","medio_pago":"efectivo","creado_en":"2026-11-30T12:00:00","duplicada":true}""")
        assertTrue(v.duplicada)
        assertEquals(Dinero.parse("5000.00"), Dinero.parse(v.total))
    }

    @Test
    fun fiadoPendienteTraeSaldoComoTexto() {
        val f = json.decodeFromString(FiadoPendiente.serializer(),
            """{"venta_id":7,"cliente_nombre":"Juana","creado_en":"x","total":"6000.00","pagado":"2000.00","saldo":"4000.00"}""")
        assertEquals("4000.00", f.saldo)
    }
}
