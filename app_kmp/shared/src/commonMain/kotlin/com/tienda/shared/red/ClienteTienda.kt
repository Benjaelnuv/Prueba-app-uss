package com.tienda.shared.red

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive


/** Resultado crudo de un envío. SinConexion = no hubo respuesta (timeout, sin red, etc.). */
sealed interface RespuestaCruda {
    data class Recibida(val codigo: Int, val cuerpo: String) : RespuestaCruda
    data object SinConexion : RespuestaCruda
}

/** Abstrae el envío para que la cola se pruebe sin red real. */
interface EnvioRed {
    suspend fun enviar(metodo: String, ruta: String, cuerpoJson: String?): RespuestaCruda
}

class ErrorApi(val codigo: Int, val detalle: String) : Exception("HTTP $codigo: $detalle")
class SinConexionException : Exception("Sin conexión con el servidor")

/**
 * Cliente HTTP del backend. Las lecturas son tipadas; las escrituras pasan por EnvioRed
 * con el JSON ya persistido en la cola (mismo cuerpo en cada reintento).
 */
class ClienteTienda(
    baseUrl: String,
    engine: HttpClientEngine,
) : EnvioRed {
    private val base = baseUrl.trimEnd('/')
    val url: String get() = base
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val http = HttpClient(engine) {
        expectSuccess = false
        install(ContentNegotiation) { json(json) }
    }

    @Volatile
    var token: String? = null
        private set

    fun fijarToken(valor: String?) {
        token = valor
    }

    suspend fun login(email: String, password: String): LoginRespuesta {
        val cuerpo = json.encodeToString(LoginDto(email, password))
        val respuesta: LoginRespuesta = solicitar("POST", "/api/auth/login", cuerpo, LoginRespuesta.serializer())
        token = respuesta.accessToken
        return respuesta
    }

    suspend fun cierres(): List<CierreResumen> =
        solicitar("GET", "/api/cierres", null, kotlinx.serialization.builtins.ListSerializer(CierreResumen.serializer()))

    suspend fun insumos(): List<InsumoDetalle> =
        solicitar("GET", "/api/insumos", null, kotlinx.serialization.builtins.ListSerializer(InsumoDetalle.serializer()))

    suspend fun receta(almuerzoId: Long): List<RecetaLinea> =
        solicitar("GET", "/api/almuerzos/$almuerzoId/receta", null,
            kotlinx.serialization.builtins.ListSerializer(RecetaLinea.serializer()))

    suspend fun costos(): List<CostoAlmuerzo> =
        solicitar("GET", "/api/almuerzos/costos", null, kotlinx.serialization.builtins.ListSerializer(CostoAlmuerzo.serializer()))

    /** CSV del período (solo dueño). Devuelve el texto sin el BOM inicial. */
    suspend fun exportarCsv(tipo: String, desde: String, hasta: String): String {
        val cruda = enviar("GET", "/api/exportes/$tipo.csv?desde=$desde&hasta=$hasta", null)
        return when (cruda) {
            RespuestaCruda.SinConexion -> throw SinConexionException()
            is RespuestaCruda.Recibida -> if (cruda.codigo in 200..299) cruda.cuerpo.removePrefix("\uFEFF")
                                          else throw ErrorApi(cruda.codigo, detalleDe(cruda.cuerpo))
        }
    }

    /** Historial de ventas del local (solo dueño), más recientes primero. Incluye las anuladas. */
    suspend fun ventas(): List<VentaResumen> =
        solicitar("GET", "/api/ventas", null, kotlinx.serialization.builtins.ListSerializer(VentaResumen.serializer()))

    suspend fun vendedores(): List<VendedorResumen> =
        solicitar("GET", "/api/usuarios", null, kotlinx.serialization.builtins.ListSerializer(VendedorResumen.serializer()))

    suspend fun stock(): List<StockDto> =
        solicitar("GET", "/api/stock", null, kotlinx.serialization.builtins.ListSerializer(StockDto.serializer()))

    suspend fun almuerzos(): List<AlmuerzoResumen> =
        solicitar("GET", "/api/almuerzos", null, kotlinx.serialization.builtins.ListSerializer(AlmuerzoResumen.serializer()))

    suspend fun encargos(estado: String? = null): List<EncargoResumen> {
        val ruta = if (estado == null) "/api/encargos" else "/api/encargos?estado=$estado"
        return solicitar("GET", ruta, null, kotlinx.serialization.builtins.ListSerializer(EncargoResumen.serializer()))
    }

    suspend fun fiados(): List<FiadoPendiente> =
        solicitar("GET", "/api/fiados", null, kotlinx.serialization.builtins.ListSerializer(FiadoPendiente.serializer()))

    suspend fun metricas(periodo: String, fecha: String? = null): MetricasRespuesta {
        val ruta = if (fecha == null) "/api/metricas?periodo=$periodo" else "/api/metricas?periodo=$periodo&fecha=$fecha"
        return solicitar("GET", ruta, null, MetricasRespuesta.serializer())
    }

    suspend fun textoWhatsapp(): String {
        val cruda = enviar("GET", "/api/menu-del-dia/whatsapp", null)
        return when (cruda) {
            is RespuestaCruda.Recibida -> if (cruda.codigo in 200..299) cruda.cuerpo else throw ErrorApi(cruda.codigo, cruda.cuerpo)
            RespuestaCruda.SinConexion -> throw SinConexionException()
        }
    }

    private suspend fun <T> solicitar(metodo: String, ruta: String, cuerpo: String?, serializer: DeserializationStrategy<T>): T {
        return when (val r = enviar(metodo, ruta, cuerpo)) {
            RespuestaCruda.SinConexion -> throw SinConexionException()
            is RespuestaCruda.Recibida -> {
                if (r.codigo !in 200..299) throw ErrorApi(r.codigo, detalleDe(r.cuerpo))
                json.decodeFromString(serializer, r.cuerpo)
            }
        }
    }

    override suspend fun enviar(metodo: String, ruta: String, cuerpoJson: String?): RespuestaCruda = try {
        val respuesta = http.request(base + ruta) {
            method = HttpMethod.parse(metodo)
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            if (cuerpoJson != null) {
                contentType(ContentType.Application.Json)
                setBody(cuerpoJson)
            }
        }
        RespuestaCruda.Recibida(respuesta.status.value, respuesta.bodyAsText())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        RespuestaCruda.SinConexion
    }

    fun cerrar() = http.close()

    /** Extrae "detail" del error FastAPI; si no es JSON, devuelve el texto tal cual. */
    fun detalleDe(cuerpo: String): String = runCatching {
        json.parseToJsonElement(cuerpo).jsonObject["detail"]?.jsonPrimitive?.content
    }.getOrNull() ?: cuerpo.take(200)
}
