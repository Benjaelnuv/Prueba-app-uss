package com.tienda.shared

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import com.tienda.shared.sesion.AlmacenSesion
import com.tienda.shared.sesion.SesionGuardada
import com.tienda.shared.sesion.codificarSesion
import com.tienda.shared.sesion.decodificarSesion

/** Sesión en Android: EncryptedSharedPreferences con la clave AES-256 del Android Keystore. */
class AlmacenSesionAndroid(contexto: Context) : AlmacenSesion {
    private val prefs = EncryptedSharedPreferences.create(
        "sesion_tienda",
        MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),   // clave AES-256 en el Android Keystore
        contexto,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    override suspend fun guardar(sesion: SesionGuardada) {
        prefs.edit().putString(CLAVE, codificarSesion(sesion)).apply()
    }

    override suspend fun leer(): SesionGuardada? = prefs.getString(CLAVE, null)?.let(::decodificarSesion)

    override suspend fun borrar() {
        prefs.edit().remove(CLAVE).apply()
    }

    private companion object {
        const val CLAVE = "sesion"
    }
}
