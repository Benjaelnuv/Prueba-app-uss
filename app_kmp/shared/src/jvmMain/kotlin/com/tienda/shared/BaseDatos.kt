package com.tienda.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.tienda.db.TiendaDb
import java.io.File
import java.sql.DriverManager

/**
 * Base SQLite local en escritorio. ":memory:" para pruebas.
 * La versión del esquema va en PRAGMA user_version. Las bases de la Fase 3 no la tenían
 * (equivalen a la versión 1) y se migran al abrirlas, sin perder el outbox.
 */
fun crearTiendaDbEscritorio(ruta: String): TiendaDb {
    val nueva = ruta == ":memory:" || !File(ruta).exists()
    val driver = JdbcSqliteDriver("jdbc:sqlite:$ruta")
    if (nueva) {
        TiendaDb.Schema.create(driver)
        driver.execute(null, "PRAGMA user_version = ${TiendaDb.Schema.version}", 0, null)
    } else {
        val actual = leerVersion(ruta).let { if (it == 0L) 1L else it }
        if (actual < TiendaDb.Schema.version) {
            TiendaDb.Schema.migrate(driver, actual, TiendaDb.Schema.version)
            driver.execute(null, "PRAGMA user_version = ${TiendaDb.Schema.version}", 0, null)
        }
    }
    return TiendaDb(driver)
}

/** Versión del esquema de un archivo existente (0 si nunca se fijó). */
fun leerVersionEsquema(ruta: String): Long = leerVersion(ruta)

private fun leerVersion(ruta: String): Long =
    DriverManager.getConnection("jdbc:sqlite:$ruta").use { conn ->
        conn.createStatement().use { st ->
            st.executeQuery("PRAGMA user_version").use { rs -> if (rs.next()) rs.getLong(1) else 0L }
        }
    }
