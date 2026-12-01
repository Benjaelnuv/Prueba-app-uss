package com.tienda.shared.sync

import com.tienda.shared.red.EnvioRed
import com.tienda.shared.red.RespuestaCruda
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

const val MENSAJE_DUPLICADA = "Ya estaba registrada en el servidor: no se duplicó"

enum class Motivo { SIN_CONEXION, SESION_EXPIRADA, SERVIDOR_NO_DISPONIBLE }

/** Estado visible en la UI: "Sincronizado", "Pendiente (N)" o "Sin conexión". */
data class EstadoSync(
    val pendientes: Long = 0,
    val conflictos: Long = 0,
    val motivo: Motivo? = null,
) {
    val etiqueta: String
        get() = when {
            motivo == Motivo.SIN_CONEXION -> "Sin conexión · pendientes: $pendientes"
            motivo == Motivo.SESION_EXPIRADA -> "Sesión expirada · inicie sesión"
            motivo == Motivo.SERVIDOR_NO_DISPONIBLE -> "Servidor no disponible · pendientes: $pendientes"
            pendientes > 0 -> "Pendiente ($pendientes)"
            conflictos > 0 -> "Sincronizado · $conflictos con conflicto"
            else -> "Sincronizado"
        }
}

data class ResumenSync(
    val sincronizadas: Int,
    val conflictos: Int,
    val rechazadas: Int,
    val pendientesRestantes: Long,
    val motivo: Motivo?,
)

/**
 * Cola offline-first. Reglas:
 * - Las operaciones se persisten antes de enviarse (con su client_uuid y cuerpo fijos).
 * - Se envían en orden de creación. Ante red caída se detiene y reintenta más tarde.
 * - 2xx (incluida la respuesta "duplicada") => SINCRONIZADA. Nunca se reenvía.
 * - 409 => CONFLICTO: no se reintenta (el contenido no coincide con el original).
 * - 401 => se detiene y queda pendiente hasta iniciar sesión de nuevo.
 * - Otro 4xx => RECHAZADA (error definitivo). 408, 429 y 5xx => pendiente con reintento.
 */
class ColaSincronizacion(
    private val almacen: AlmacenOutbox,
    private val envio: EnvioRed,
    private val intervaloNormalMs: Long = 10_000L,
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val canalDespertar = Channel<Unit>(Channel.CONFLATED)
    private val _estado = MutableStateFlow(EstadoSync())
    val estado: StateFlow<EstadoSync> = _estado.asStateFlow()

    suspend fun encolar(tipo: String, clientUuid: String, metodo: String, ruta: String, cuerpo: String): Long {
        val id = almacen.insertar(NuevaOperacion(tipo, clientUuid, metodo, ruta, cuerpo, ahoraEpochMs()))
        actualizarContadores(null)
        return id
    }

    /** Envía todo lo pendiente en orden. Devuelve un resumen; nunca lanza por caídas de red. */
    suspend fun procesarPendientes(): ResumenSync = mutex.withLock {
        var sincronizadas = 0
        var conflictos = 0
        var rechazadas = 0
        var motivo: Motivo? = null

        for (op in almacen.pendientes()) {
            when (val r = envio.enviar(op.metodo, op.ruta, op.cuerpo)) {
                RespuestaCruda.SinConexion -> {
                    almacen.registrarIntento(op.id, "Sin conexión: se reintentará")
                    motivo = Motivo.SIN_CONEXION
                    break
                }
                is RespuestaCruda.Recibida -> when {
                    r.codigo in 200..299 -> {
                        almacen.cambiarEstado(op.id, EstadoOperacion.SINCRONIZADA,
                            if (esDuplicada(r.cuerpo)) MENSAJE_DUPLICADA else null)
                        sincronizadas++
                    }
                    r.codigo == 409 -> {
                        almacen.cambiarEstado(op.id, EstadoOperacion.CONFLICTO, detalle(r.cuerpo))
                        conflictos++
                    }
                    r.codigo == 401 -> {
                        almacen.registrarIntento(op.id, "Sesión expirada: inicie sesión de nuevo")
                        motivo = Motivo.SESION_EXPIRADA
                        break
                    }
                    r.codigo in setOf(408, 429) || r.codigo >= 500 -> {
                        almacen.registrarIntento(op.id, "Servidor no disponible (HTTP ${r.codigo})")
                        motivo = Motivo.SERVIDOR_NO_DISPONIBLE
                        break
                    }
                    else -> {
                        almacen.cambiarEstado(op.id, EstadoOperacion.RECHAZADA, detalle(r.cuerpo))
                        rechazadas++
                    }
                }
            }
        }
        val resumen = ResumenSync(sincronizadas, conflictos, rechazadas, almacen.contar(EstadoOperacion.PENDIENTE), motivo)
        actualizarContadores(motivo)
        resumen
    }

    /**
     * Despierta el bucle ahora mismo (p. ej. el sistema avisó que volvió la señal).
     * Varias llamadas seguidas se funden en una sola. Seguro desde cualquier hilo.
     */
    fun despertar() {
        canalDespertar.trySend(Unit)
    }

    /**
     * Bucle de reintento automático: revisa cada 10 s; tras fallos de red espera más
     * (5 s, 10 s... tope 60 s). Se despierta de inmediato con despertar().
     */
    suspend fun bucleDeReintentos() {
        var fallos = 0
        while (currentCoroutineContext().isActive) {
            val resumen = try {
                procesarPendientes()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            fallos = if (resumen == null || resumen.motivo != null) fallos + 1 else 0
            val espera = if (fallos == 0) intervaloNormalMs else esperaTrasFallos(fallos)
            withTimeoutOrNull(espera) { canalDespertar.receive() }
        }
    }

    private suspend fun actualizarContadores(motivo: Motivo?) {
        _estado.value = EstadoSync(
            pendientes = almacen.contar(EstadoOperacion.PENDIENTE),
            conflictos = almacen.contar(EstadoOperacion.CONFLICTO),
            motivo = motivo,
        )
    }

    private fun detalle(cuerpo: String): String = runCatching {
        json.parseToJsonElement(cuerpo).jsonObject["detail"]?.jsonPrimitive?.content
    }.getOrNull() ?: cuerpo.take(200)
}
