package com.tienda.shared.sync

import com.tienda.db.TiendaDb
import com.tienda.shared.dominio.Almuerzo
import com.tienda.shared.dominio.Dinero
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class EstadoOperacion { PENDIENTE, SINCRONIZADA, CONFLICTO, RECHAZADA }

data class OperacionOutbox(
    val id: Long,
    val tipo: String,
    val clientUuid: String,
    val metodo: String,
    val ruta: String,
    val cuerpo: String,
    val estado: EstadoOperacion,
    val intentos: Int,
    val mensaje: String?,
    val creadoEn: Long,
    val localId: String,
    val usuarioId: String,
)

data class NuevaOperacion(
    val tipo: String,
    val clientUuid: String,
    val metodo: String,
    val ruta: String,
    val cuerpo: String,
    val creadoEn: Long,
    val localId: String,
    val usuarioId: String,
)

/** Persistencia de la cola. Implementaciones: SQLDelight (producción) y memoria (pruebas). */
interface AlmacenOutbox {
    suspend fun insertar(op: NuevaOperacion): Long
    suspend fun pendientesDe(identidad: Identidad): List<OperacionOutbox>
    suspend fun contarPendientesDe(identidad: Identidad): Long
    suspend fun contarPendientesTotal(): Long
    suspend fun recientes(limite: Int): List<OperacionOutbox>
    suspend fun contar(estado: EstadoOperacion): Long
    suspend fun cambiarEstado(id: Long, estado: EstadoOperacion, mensaje: String?)
    suspend fun registrarIntento(id: Long, mensaje: String?)
}

/** Caché local del menú para poder vender sin red. */
interface CacheMenu {
    suspend fun guardarMenu(almuerzos: List<Almuerzo>)
    suspend fun menu(): List<Almuerzo>
}

/** Implementación SQLDelight. Consultas en Dispatchers.Default, nunca en el hilo de la UI. */
class SqlDelightAlmacen(private val db: TiendaDb) : AlmacenOutbox, CacheMenu {

    override suspend fun insertar(op: NuevaOperacion): Long = withContext(Dispatchers.Default) {
        db.outboxQueries.insertarOperacion(op.tipo, op.clientUuid, op.metodo, op.ruta, op.cuerpo,
            op.creadoEn, op.localId, op.usuarioId)
        db.outboxQueries.ultimoId().executeAsOne()
    }

    override suspend fun pendientesDe(identidad: Identidad): List<OperacionOutbox> = withContext(Dispatchers.Default) {
        db.outboxQueries.pendientesDeSesion(identidad.localId, identidad.usuarioId).executeAsList().map { it.aModelo() }
    }

    override suspend fun contarPendientesDe(identidad: Identidad): Long = withContext(Dispatchers.Default) {
        db.outboxQueries.contarPendientesDeSesion(identidad.localId, identidad.usuarioId).executeAsOne()
    }

    override suspend fun contarPendientesTotal(): Long = withContext(Dispatchers.Default) {
        db.outboxQueries.contarPendientesTotal().executeAsOne()
    }

    override suspend fun recientes(limite: Int): List<OperacionOutbox> = withContext(Dispatchers.Default) {
        db.outboxQueries.recientes(limite.toLong()).executeAsList().map { it.aModelo() }
    }

    override suspend fun contar(estado: EstadoOperacion): Long = withContext(Dispatchers.Default) {
        db.outboxQueries.contarPorEstado(estado.name).executeAsOne()
    }

    override suspend fun cambiarEstado(id: Long, estado: EstadoOperacion, mensaje: String?) = withContext(Dispatchers.Default) {
        db.outboxQueries.cambiarEstado(estado.name, mensaje, id)
    }

    override suspend fun registrarIntento(id: Long, mensaje: String?) = withContext(Dispatchers.Default) {
        db.outboxQueries.registrarIntento(mensaje, id)
    }

    override suspend fun guardarMenu(almuerzos: List<Almuerzo>) = withContext(Dispatchers.Default) {
        db.outboxQueries.limpiarMenu()
        almuerzos.forEach {
            db.outboxQueries.guardarAlmuerzo(it.id, it.nombre, it.precio.toString(), it.porciones.toLong())
        }
    }

    override suspend fun menu(): List<Almuerzo> = withContext(Dispatchers.Default) {
        db.outboxQueries.listarMenu().executeAsList().map {
            Almuerzo(it.almuerzo_id, it.nombre, Dinero.parse(it.precio), it.porciones.toInt())
        }
    }

    private fun com.tienda.db.Operacion.aModelo() = OperacionOutbox(
        id = id,
        tipo = tipo,
        clientUuid = client_uuid,
        metodo = metodo,
        ruta = ruta,
        cuerpo = cuerpo,
        estado = EstadoOperacion.valueOf(estado),
        intentos = intentos.toInt(),
        mensaje = mensaje,
        creadoEn = creado_en,
        localId = local_id,
        usuarioId = usuario_id,
    )
}
