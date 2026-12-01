package com.tienda.app

import com.tienda.db.TiendaDb
import com.tienda.shared.TiendaApp
import com.tienda.shared.red.ClienteTienda
import com.tienda.shared.sync.ColaSincronizacion
import com.tienda.shared.sync.SqlDelightAlmacen
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Ensambla la fachada una sola vez por servidor y arranca el bucle de reintentos.
 * Así, cambiar de intento de login no crea bucles duplicados.
 */
class Ensamblaje(
    private val db: TiendaDb,
    private val motor: () -> HttpClientEngine,
    private val scope: CoroutineScope,
) {
    private var url: String? = null
    private var app: TiendaApp? = null

    fun obtener(baseUrl: String): TiendaApp {
        app?.takeIf { url == baseUrl }?.let { return it }
        val cliente = ClienteTienda(baseUrl, motor())
        val almacen = SqlDelightAlmacen(db)
        val cola = ColaSincronizacion(almacen, cliente)
        val nueva = TiendaApp(cliente, almacen, almacen, cola)
        scope.launch { cola.bucleDeReintentos() }
        url = baseUrl
        app = nueva
        return nueva
    }
}
