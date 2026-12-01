"""Utilidades compartidas por la batería de pruebas."""
import os
import socket
from datetime import UTC, datetime, timedelta

import jwt
import psycopg
from psycopg.rows import dict_row

from app.config import Config
from app.seguridad import ALGORITMO, hashear_password

URL_TEST = os.environ.get(
    "TEST_DATABASE_URL", "postgresql://tienda:tienda@localhost:5432/tienda_test"
)
SECRETO = "secreto-de-pruebas-con-mas-de-32-caracteres-ok"
PASSWORD = "clave-de-prueba-segura-1"


def config_prueba(ping: float = 15.0) -> Config:
    return Config(database_url=URL_TEST, jwt_secret=SECRETO, jwt_minutos=60,
                  pool_min=1, pool_max=5, sse_ping_segundos=ping)


def sql(consulta: str, params=()):
    """Ejecuta SQL directo (fuera de la API) para preparar o verificar datos."""
    with psycopg.connect(URL_TEST, autocommit=True, row_factory=dict_row) as conn:
        cursor = conn.execute(consulta, params)
        return cursor.fetchall() if cursor.description else None


def sembrar_local(nombre: str, zona: str = "America/Santiago") -> str:
    fila = sql("INSERT INTO locales (nombre, zona_horaria) VALUES (%s, %s) RETURNING id",
               (nombre, zona))[0]
    return str(fila["id"])


def sembrar_usuario(local_id: str | None, email: str, rol: str) -> str:
    fila = sql(
        "INSERT INTO usuarios (local_id, email, password_hash, rol) VALUES (%s, %s, %s, %s) RETURNING id",
        (local_id, email, hashear_password(PASSWORD), rol),
    )[0]
    return str(fila["id"])


def login(client, email: str, password: str = PASSWORD):
    return client.post("/api/auth/login", json={"email": email, "password": password})


def token_de(client, email: str) -> str:
    respuesta = login(client, email)
    assert respuesta.status_code == 200, respuesta.text
    return respuesta.json()["access_token"]


def auth(token: str) -> dict:
    return {"Authorization": f"Bearer {token}"}


def token_forjado(usuario_id: str, local_id: str | None, rol: str, minutos: int = 60) -> str:
    ahora = datetime.now(UTC)
    payload = {"sub": usuario_id, "local_id": local_id, "rol": rol,
               "iat": ahora, "exp": ahora + timedelta(minutes=minutos)}
    return jwt.encode(payload, SECRETO, algorithm=ALGORITMO)


def puerto_libre() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]
