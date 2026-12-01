package com.tienda.shared

import com.tienda.shared.sync.Identidad
import com.tienda.shared.sync.SqlDelightAlmacen
import kotlinx.coroutines.runBlocking
import java.io.File
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Una base de la Fase 3 (esquema v1, sin versión) se migra a v3 y descarta las operaciones huérfanas. */
class MigracionEsquemaTest {

    @Test
    fun baseDeLaFase3SeMigraYDescartaHuerfanas() = runBlocking {
        val archivo = File.createTempFile("tienda-v1", ".db").apply { delete(); deleteOnExit() }
        DriverManager.getConnection("jdbc:sqlite:${archivo.path}").use { conn ->
            conn.createStatement().use { st ->
                st.executeUpdate("""CREATE TABLE operacion (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, tipo TEXT NOT NULL, client_uuid TEXT NOT NULL,
                    metodo TEXT NOT NULL, ruta TEXT NOT NULL, cuerpo TEXT NOT NULL,
                    estado TEXT NOT NULL CHECK (estado IN ('PENDIENTE','SINCRONIZADA','CONFLICTO','RECHAZADA')),
                    intentos INTEGER NOT NULL DEFAULT 0, mensaje TEXT, creado_en INTEGER NOT NULL)""")
                st.executeUpdate("""CREATE TABLE menu_cache (almuerzo_id INTEGER NOT NULL PRIMARY KEY,
                    nombre TEXT NOT NULL, precio TEXT NOT NULL, porciones INTEGER NOT NULL)""")
                st.executeUpdate("""INSERT INTO operacion (tipo, client_uuid, metodo, ruta, cuerpo, estado, intentos, creado_en)
                    VALUES ('venta', 'uuid-vieja', 'POST', '/api/ventas', '{}', 'PENDIENTE', 0, 1)""")
            }
        }
        assertEquals(0L, leerVersionEsquema(archivo.path))

        val db = crearTiendaDbEscritorio(archivo.path)
        assertEquals(3L, leerVersionEsquema(archivo.path))
        // Las operaciones huérfanas de la Fase 3 (sin sesión) se descartan al migrar
        val almacen = SqlDelightAlmacen(db)
        assertEquals(0L, almacen.contarPendientesTotal())
        assertEquals(0, almacen.recientes(5).size)
    }
}
