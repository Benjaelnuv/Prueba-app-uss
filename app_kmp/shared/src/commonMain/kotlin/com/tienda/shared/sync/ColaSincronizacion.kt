package com.tienda.shared.sync

import com.tienda.shared.red.EnvioRed
import com.tienda.shared.red.RespuestaCruda
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

const val MENSAJE_DUPLICADA = "Ya estaba registrada en el servidor: no se duplicó"

enum class Motivo { SIN_CONEXION, SESION_EXPIRADA, SERVIDOR_NO_DISPONIBLE, SIN_SESION, ACCESO_REVOCADO }

/** Estado visible en la UI: "Sincronizado", "Pendiente (N)", "Sin conexión"... */
data class EstadoSync(
    val pendientes: Long = 0,
    val ajenas: Long = 0,
    val conflictos: Long = 0,
    val motivo: Motivo? = null,
) {
    val etiqueta: String
        get() {
            val otra = if (ajenas > 0) " · $ajenas de otra sesión" else ""
            return when {
                motivo == Motivo.SIN_SESION -> "Sin sesión$otra"
                motivo == Motivo.SIN_CONEXION -> "Sin conexión · pendientes: $pendientes$otra"
                motivo == Motivo.SESION_EXPIRADA -> "Sesión expirada · inicie sesión"
                motivo == Motivo.ACCESO_REVOCADO -> "Acceso revocado · contacte al dueño · pendientes: $pendientes"
                motivo == Motivo.SERVIDOR_NO_DISPONIBLE -> "Servidor no disponible · pendientes: $pendientes$otra"
                pendientes > 0 -> "Pendiente ($pendientes)$otra"
                conflictos > 0 -> "Sincronizado · $conflictos con conflicto$otra"
                else -> "Sincronizado$otra"
            }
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
 * Cola offline-first con aislamiento por sesión.
 * - Cada operación queda ligada al (local_id, usuario_id) de la sesión que la creó.
 * - Solo se envían las operaciones de la sesión ACTIVA. Las de otra sesión esperan a que
 *   su dueño vuelva a entrar: nunca se envían con el token de otro usuario ni de otro local.
 * - Sin sesión activa no se encola ni se envía nada.
 * - 2xx (incluida la respuesta "duplicada") => SINCRONIZADA. Nunca se reenvía.
 * - 409 => CONFLICTO (no se reintenta). 401 => se detiene y queda pendiente.
 * - Otro 4xx => RECHAZADA. 408, 429 y 5xx => pendiente con reintento.
 */
class ColaSincronizacion(
    private val almacen: AlmacenOutbox,
    private val envio: EnvioRed,
    private val intervaloNormalMs: Long = 10_000L,
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val canalDespertar = Channel<Unit>(Channel.CONFLATED)
    private val _estado = MutableStateFlow(EstadoSync(motivo = Motivo.SIN_SESION))
    val estado: StateFlow<EstadoSync> = _estado.asStateFlow()

    @Volatile
    private var identidad: Identidad? = null

    /** Fija la sesión activa (null al cerrar sesión). Debe ir junto con el token del cliente. */
    suspend fun fijarIdentidad(nueva: Identidad?) {
        identidad = nueva
        refrescar(null)
    }

    val identidadActiva: Identidad? get() = identidad

    suspend fun encolar(tipo: String, clientUuid: String, metodo: String, ruta: String, cuerpo: String): Long {
        val yo = identidad ?: throw IllegalStateException("Sin sesión activa: inicie sesión para registrar operaciones")
        val id = almacen.insertar(NuevaOperacion(tipo, clientUuid, metodo, ruta, cuerpo, ahoraEpochMs(), yo.localId, yo.usuarioId))
        refrescar(null)
        return id
    }

    /** Envía lo pendiente DE LA SESIÓN ACTIVA, en orden. Nunca lanza por caídas de red. */
    suspend fun procesarPendientes(): ResumenSync = mutex.withLock {
        val yo = identidad ?: return@withLock ResumenSync(0, 0, 0, 0, Motivo.SIN_SESION).also { refrescar(Motivo.SIN_SESION) }

        var sincronizadas = 0
        var conflictos = 0
        var rechazadas = 0
        var motivo: Motivo? = null

        for (op in almacen.pendientesDe(yo)) {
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
                    r.codigo == 403 -> {
                        // Acceso revocado (vendedor desactivado o local suspendido): se pausa, nada se borra
                        almacen.registrarIntento(op.id, "Acceso revocado: contacte al dueño")
                        motivo = Motivo.ACCESO_REVOCADO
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
        val resumen = ResumenSync(sincronizadas, conflictos, rechazadas,
            almacen.contarPendientesDe(yo), motivo)
        refrescar(motivo)
        resumen
    }

    /** Despierta el bucle ahora mismo (p. ej. el sistema avisó que volvió la señal). */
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

    private suspend fun refrescar(motivo: Motivo?) {
        val yo = identidad
        val pendientesSesion = yo?.let { almacen.contarPendientesDe(it) } ?: 0L
        val pendientesTotal = almacen.contarPendientesTotal()
        _estado.value = EstadoSync(
            pendientes = pendientesSesion,
            ajenas = (pendientesTotal - pendientesSesion).coerceAtLeast(0),
            conflictos = almacen.contar(EstadoOperacion.CONFLICTO),
            motivo = motivo ?: if (yo == null) Motivo.SIN_SESION else null,
        )
    }

    private fun detalle(cuerpo: String): String = runCatching {
        json.parseToJsonElement(cuerpo).jsonObject["detail"]?.jsonPrimitive?.content
    }.getOrNull() ?: cuerpo.take(200)
}
