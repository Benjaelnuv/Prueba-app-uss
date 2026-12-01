import os
import threading
import time

# Antes de importar la app: perfil rápido de Argon2 y entorno de pruebas (solo para la suite).
os.environ["ARGON2_PERFIL"] = "pruebas"
os.environ["ENTORNO"] = "pruebas"

import psycopg
import pytest
import uvicorn
from fastapi.testclient import TestClient

from app.main import crear_app
from app.migrador import migrar
from tests.ayudas import URL_TEST, config_prueba, puerto_libre, sembrar_local, sembrar_usuario, sql, token_de


@pytest.fixture(scope="session", autouse=True)
def base_de_datos():
    """Base de pruebas limpia y migrada al inicio de la sesión."""
    with psycopg.connect(URL_TEST, autocommit=True) as conn:
        conn.execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public;")
    migrar(URL_TEST)
    yield


@pytest.fixture(autouse=True)
def datos_limpios(base_de_datos):
    """Antes de cada prueba se vacían los datos de negocio (el esquema se conserva)."""
    sql("TRUNCATE locales, usuarios CASCADE")
    yield


@pytest.fixture(scope="session")
def client(base_de_datos):
    with TestClient(crear_app(config_prueba())) as c:
        yield c


@pytest.fixture(autouse=True)
def limitador_limpio(client):
    """Cada prueba empieza con el límite de intentos de login sin bloqueos."""
    client.app.state.limitador.reiniciar()
    yield


@pytest.fixture(scope="session")
def servidor_real(base_de_datos):
    """Servidor HTTP real (uvicorn en hilo aparte) para probar SSE y concurrencia."""
    puerto = puerto_libre()
    app = crear_app(config_prueba(ping=1.0))
    servidor = uvicorn.Server(uvicorn.Config(app, host="127.0.0.1", port=puerto, log_level="warning"))
    hilo = threading.Thread(target=servidor.run, daemon=True)
    hilo.start()
    for _ in range(200):
        if servidor.started:
            break
        time.sleep(0.05)
    assert servidor.started, "El servidor de pruebas no arrancó"
    yield f"http://127.0.0.1:{puerto}"
    servidor.should_exit = True
    hilo.join(timeout=10)


@pytest.fixture
def escenario(client):
    """Dos locales con dueño y vendedor cada uno, más un superadmin."""
    local_a = sembrar_local("Local A")
    local_b = sembrar_local("Local B")
    usuarios = {
        "sa": sembrar_usuario(None, "admin@plataforma.cl", "superadmin"),
        "a_dueno": sembrar_usuario(local_a, "dueno@a.cl", "dueno"),
        "a_vendedor": sembrar_usuario(local_a, "vendedor@a.cl", "vendedor"),
        "b_dueno": sembrar_usuario(local_b, "dueno@b.cl", "dueno"),
        "b_vendedor": sembrar_usuario(local_b, "vendedor@b.cl", "vendedor"),
    }
    tokens = {
        "sa": token_de(client, "admin@plataforma.cl"),
        "a_dueno": token_de(client, "dueno@a.cl"),
        "a_vendedor": token_de(client, "vendedor@a.cl"),
        "b_dueno": token_de(client, "dueno@b.cl"),
        "b_vendedor": token_de(client, "vendedor@b.cl"),
    }
    return {"local_a": local_a, "local_b": local_b, "usuarios": usuarios, "tokens": tokens}
