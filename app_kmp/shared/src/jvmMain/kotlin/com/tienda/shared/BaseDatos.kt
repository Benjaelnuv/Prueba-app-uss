package com.tienda.shared

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.tienda.db.TiendaDb
import java.io.File

/** Base SQLite local en escritorio. ":memory:" para pruebas. Crea el esquema si es nueva. */
fun crearTiendaDbEscritorio(ruta: String): TiendaDb {
    val nueva = ruta == ":memory:" || !File(ruta).exists()
    val driver = JdbcSqliteDriver("jdbc:sqlite:$ruta")
    if (nueva) TiendaDb.Schema.create(driver)
    return TiendaDb(driver)
}
