"""Endurecimiento: rate limit de login (429), configuración de producción, rotación de JWT y cabeceras."""
import pytest
from fastapi.testclient import TestClient

from app.config import Config, ConfigInsegura
from app.main import crear_app
from app.ratelimit import LimitadorLogin
from app.seguridad import crear_token, leer_token
from tests.ayudas import PASSWORD, SECRETO, URL_TEST, auth, config_prueba, login
import jwt


# ---------------------------------------------------------------- rate limit

def test_login_bloquea_con_429_tras_demasiados_fallos(client, escenario):
    for _ in range(5):
        assert login(client, "dueno@a.cl", "clave-mal-1").status_code == 401
    bloqueado = login(client, "dueno@a.cl", PASSWORD)            # ni siquiera la clave correcta entra
    assert bloqueado.status_code == 429
    assert int(bloqueado.headers["Retry-After"]) > 0


def test_el_bloqueo_expira_y_un_acierto_limpia_los_fallos(client, escenario):
    limitador = client.app.state.limitador
    limitador.max_intentos, limitador.bloqueo_s = 3, 1
    try:
        for _ in range(3):
            login(client, "vendedor@a.cl", "mal-mal-mal-1")
        assert login(client, "vendedor@a.cl", PASSWORD).status_code == 429
        import time; time.sleep(1.1)
        assert login(client, "vendedor@a.cl", PASSWORD).status_code == 200
        # tras un acierto, los fallos previos no cuentan
        login(client, "vendedor@a.cl", "mal-mal-mal-1")
        assert login(client, "vendedor@a.cl", "mal-mal-mal-1").status_code == 401
    finally:
        limitador.max_intentos, limitador.bloqueo_s = 5, 900
        limitador.limpiar("correo:vendedor@a.cl")


def test_el_limite_es_por_correo_no_bloquea_a_otros_usuarios(client, escenario):
    for _ in range(5):
        login(client, "dueno@b.cl", "mal-mal-mal-1")
    assert login(client, "dueno@a.cl", PASSWORD).status_code == 200


def test_limitador_puro_con_reloj_inyectado():
    t = [0.0]
    lim = LimitadorLogin(max_intentos=2, ventana_s=10, bloqueo_s=60, reloj=lambda: t[0])
    lim.registrar_fallo("k"); lim.registrar_fallo("k")
    assert lim.segundos_bloqueado("k") > 0
    t[0] = 61
    assert lim.segundos_bloqueado("k") == 0


# ---------------------------------------------------------------- configuración de producción

def _prod(**cambios) -> Config:
    base = dict(database_url="postgresql://u:p@db.neon.tech/prod?sslmode=require",
                jwt_secret="Xq7-pL2_vR9mZ4tK8wB1nY6hJ3sD0fG5", jwt_minutos=60, entorno="produccion")
    base.update(cambios)
    return Config(**base)


def test_produccion_acepta_una_configuracion_robusta():
    _prod().validar_produccion()    # no lanza


@pytest.mark.parametrize("cambio,marca", [
    ({"jwt_secret": "corto"}, "32 caracteres"),
    ({"jwt_secret": "cambie-este-secreto-por-uno-largo-y-aleatorio-1234"}, "ejemplo"),
    ({"jwt_secret": "a" * 40}, "variedad"),
    ({"database_url": "postgresql://u:p@db.neon.tech/prod"}, "sslmode"),
    ({"jwt_minutos": 2000}, "JWT_MINUTOS"),
])
def test_produccion_rechaza_configuraciones_inseguras(cambio, marca):
    with pytest.raises(ConfigInsegura, match=marca):
        _prod(**cambio).validar_produccion()


def test_desarrollo_no_exige_nada_de_lo_anterior():
    config_prueba().validar_produccion()    # no lanza en desarrollo


def test_produccion_oculta_la_documentacion():
    app = crear_app(_prod(database_url=URL_TEST + "?sslmode=require"))   # no conecta: TestClient sin 'with'

    cliente = TestClient(app)
    assert cliente.get("/docs").status_code == 404
    assert cliente.get("/openapi.json").status_code == 404


def test_crear_app_en_produccion_con_config_insegura_falla_al_arrancar():
    with pytest.raises(ConfigInsegura):
        crear_app(_prod(jwt_secret="corto"))


# ---------------------------------------------------------------- rotación de clave JWT

def test_rotacion_acepta_tokens_con_la_clave_anterior_y_rechaza_claves_desconocidas():
    anterior = "clave-anterior-de-rotacion-con-32-chars-ok"
    nueva = "clave-nueva-de-rotacion-con-32-caracteres-ok"
    token_viejo = crear_token("u1", "l1", "dueno", anterior, 10)
    assert leer_token(token_viejo, [nueva, anterior])["sub"] == "u1"
    with pytest.raises(jwt.PyJWTError):
        leer_token(token_viejo, [nueva])
    with pytest.raises(jwt.PyJWTError):
        leer_token(crear_token("u1", "l1", "dueno", "otra-clave-totalmente-distinta-32+", 10), [nueva, anterior])


def test_la_api_acepta_token_firmado_con_clave_anterior(escenario):
    cfg = config_prueba()
    clave_vieja = "clave-vieja-de-la-api-con-32-caracteres-ok"
    cfg2 = Config(**{**cfg.__dict__, "jwt_secret": "clave-nueva-de-la-api-con-32-caracteres-ok",
                     "jwt_secretos_anteriores": (clave_vieja,)})
    token = crear_token(escenario["usuarios"]["a_dueno"], escenario["local_a"], "dueno", clave_vieja, 10)
    with TestClient(crear_app(cfg2)) as c:
        assert c.get("/api/almuerzos", headers=auth(token)).status_code == 200


# ---------------------------------------------------------------- cabeceras seguras

def test_respuestas_llevan_cabeceras_de_seguridad(client):
    r = client.get("/health")
    assert r.headers["X-Content-Type-Options"] == "nosniff"
    assert r.headers["X-Frame-Options"] == "DENY"
    assert r.headers["Referrer-Policy"] == "no-referrer"
    assert "frame-ancestors" in r.headers["Content-Security-Policy"]


def test_api_no_se_cachea_y_hsts_solo_con_https_o_proxy_de_confianza(client):
    assert client.get("/api/almuerzos").headers.get("Cache-Control") == "no-store"
    assert "Strict-Transport-Security" not in client.get("/health").headers
    proxy = TestClient(crear_app(Config(**{**config_prueba().__dict__, "confiar_proxy": True})))
    r = proxy.get("/health", headers={"X-Forwarded-Proto": "https"})
    assert "max-age" in r.headers["Strict-Transport-Security"]
