package com.tienda.shared.sesion

/** Sesión que sobrevive a reinicios de la app. Sin contraseña: solo el token de acceso. */
data class SesionGuardada(
    val url: String,
    val email: String,
    val token: String,
    val rol: String,
    val localId: String?,
    val expiraEn: String?,
)

/**
 * Almacenamiento de la sesión por plataforma:
 * - Android: EncryptedSharedPreferences (clave en Android Keystore).
 * - Escritorio: archivo con permisos solo del usuario (ver AlmacenSesionEscritorio).
 */
interface AlmacenSesion {
    suspend fun guardar(sesion: SesionGuardada)
    suspend fun leer(): SesionGuardada?
    suspend fun borrar()
}

/** Serialización simple clave=valor (una por línea, valores escapados). Común a las plataformas. */
internal object CodecSesion {
    private fun esc(v: String) = v.replace("\\", "\\\\").replace("\n", "\\n").replace("=", "\\e")
    private fun des(v: String) = v.replace("\\e", "=").replace("\\n", "\n").replace("\\\\", "\\")

    fun codificar(s: SesionGuardada): String = listOf(
        "url" to s.url, "email" to s.email, "token" to s.token, "rol" to s.rol,
        "local" to (s.localId ?: ""), "expira" to (s.expiraEn ?: ""),
    ).joinToString("\n") { (k, v) -> "$k=${esc(v)}" }

    fun decodificar(texto: String): SesionGuardada? {
        val mapa = texto.lines().filter { it.contains("=") }.associate { linea ->
            linea.substringBefore("=") to des(linea.substringAfter("="))
        }
        val url = mapa["url"]?.takeIf { it.isNotBlank() } ?: return null
        val token = mapa["token"]?.takeIf { it.isNotBlank() } ?: return null
        return SesionGuardada(
            url = url,
            email = mapa["email"].orEmpty(),
            token = token,
            rol = mapa["rol"].orEmpty(),
            localId = mapa["local"]?.takeIf { it.isNotBlank() },
            expiraEn = mapa["expira"]?.takeIf { it.isNotBlank() },
        )
    }
}
