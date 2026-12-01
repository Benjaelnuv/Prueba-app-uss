"""Migrador SQL versionado e idempotente.

Uso: DATABASE_URL=... python -m app.migrador

- Aplica en orden los archivos migraciones/NNN_nombre.sql que aún no estén registrados.
- Cada migración corre en su propia transacción: si falla, no deja cambios a medias.
- Guarda un checksum SHA-256: si alguien edita una migración ya aplicada, se detiene.
- Un advisory lock evita que dos instancias migren a la vez.
"""
import hashlib
import re
import sys
from dataclasses import dataclass
from pathlib import Path

import psycopg

CARPETA_MIGRACIONES = Path(__file__).resolve().parent.parent / "migraciones"
PATRON = re.compile(r"^(\d{3})_([a-z0-9_]+)\.sql$")
LOCK_ID = 746201

TABLA_CONTROL = """
CREATE TABLE IF NOT EXISTS schema_migrations (
    version     integer     PRIMARY KEY,
    nombre      text        NOT NULL,
    checksum    text        NOT NULL,
    aplicada_en timestamptz NOT NULL DEFAULT now()
)
"""


class ErrorMigracion(RuntimeError):
    pass


@dataclass(frozen=True)
class Migracion:
    version: int
    nombre: str
    sql: str
    checksum: str


def cargar_migraciones(carpeta: Path = CARPETA_MIGRACIONES) -> list[Migracion]:
    migraciones = []
    for ruta in sorted(carpeta.glob("*.sql")):
        coincide = PATRON.match(ruta.name)
        if not coincide:
            raise ErrorMigracion(f"Nombre de migración inválido: {ruta.name}")
        sql = ruta.read_text(encoding="utf-8")
        migraciones.append(Migracion(
            version=int(coincide[1]),
            nombre=ruta.name,
            sql=sql,
            checksum=hashlib.sha256(sql.encode("utf-8")).hexdigest(),
        ))
    versiones = [m.version for m in migraciones]
    if len(versiones) != len(set(versiones)):
        raise ErrorMigracion("Hay versiones de migración duplicadas")
    return migraciones


def migrar(database_url: str, carpeta: Path = CARPETA_MIGRACIONES) -> list[str]:
    """Aplica las migraciones pendientes. Devuelve los nombres aplicados en esta corrida."""
    migraciones = cargar_migraciones(carpeta)
    aplicadas: list[str] = []
    with psycopg.connect(database_url, autocommit=True) as conn:
        conn.execute("SELECT pg_advisory_lock(%s)", (LOCK_ID,))
        try:
            conn.execute(TABLA_CONTROL)
            registradas = {
                fila[0]: fila[1]
                for fila in conn.execute("SELECT version, checksum FROM schema_migrations").fetchall()
            }
            for m in migraciones:
                if m.version in registradas:
                    if registradas[m.version] != m.checksum:
                        raise ErrorMigracion(
                            f"{m.nombre} fue modificada después de aplicarse. Cree una migración nueva."
                        )
                    continue
                with conn.transaction():
                    conn.execute(m.sql)
                    conn.execute(
                        "INSERT INTO schema_migrations (version, nombre, checksum) VALUES (%s, %s, %s)",
                        (m.version, m.nombre, m.checksum),
                    )
                aplicadas.append(m.nombre)
        finally:
            conn.execute("SELECT pg_advisory_unlock(%s)", (LOCK_ID,))
    return aplicadas


if __name__ == "__main__":
    import os

    url = os.environ.get("DATABASE_URL")
    if not url:
        sys.exit("Falta DATABASE_URL")
    nuevas = migrar(url)
    print("Migraciones aplicadas:", ", ".join(nuevas) if nuevas else "ninguna (ya estaba al día)")
