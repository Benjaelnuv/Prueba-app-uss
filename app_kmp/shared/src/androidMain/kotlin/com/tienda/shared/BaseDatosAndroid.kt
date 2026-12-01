package com.tienda.shared

import android.content.Context
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.tienda.db.TiendaDb

/** Base SQLite local en Android: persiste entre cierres de la app. */
fun crearTiendaDbAndroid(contexto: Context): TiendaDb =
    TiendaDb(AndroidSqliteDriver(TiendaDb.Schema, contexto, "tienda.db"))
