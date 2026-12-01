"""Idempotencia estricta por (local_id, client_uuid) con huella del contenido.

- Mismo client_uuid y mismo contenido  -> se devuelve el registro original (sin efectos).
- Mismo client_uuid y contenido distinto -> 409 Conflict (posible error del dispositivo).
"""
import hashlib
import json
from decimal import Decimal

from fastapi import HTTPException, status

# Lista blanca de tablas: nunca se interpola un nombre de tabla que venga del usuario.
TABLAS_IDEMPOTENTES = frozenset({"ventas", "encargos", "movimientos", "pagos_fiado"})


def canon_decimal(valor: Decimal | str | int) -> str:
    """Representación canónica: 2, 2.0 y 2.00 producen la misma huella."""
    return format(Decimal(str(valor)).normalize(), "f")


def hash_payload(contenido: dict) -> str:
    canonico = json.dumps(contenido, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    return hashlib.sha256(canonico.encode("utf-8")).hexdigest()


async def buscar_idempotente(conn, tabla: str, local_id: str, client_uuid, payload_hash: str):
    """Devuelve la fila original si existe (o None). Lanza 409 si el contenido no coincide."""
    if tabla not in TABLAS_IDEMPOTENTES:
        raise ValueError(f"Tabla no permitida para idempotencia: {tabla}")
    cursor = await conn.execute(
        f"SELECT * FROM {tabla} WHERE local_id = %s AND client_uuid = %s",
        (local_id, client_uuid),
    )
    fila = await cursor.fetchone()
    if fila is None:
        return None
    # Filas anteriores a la migración 004 no tienen huella: se aceptan como originales.
    if fila.get("payload_hash") not in (None, payload_hash):
        raise HTTPException(
            status.HTTP_409_CONFLICT,
            "Este client_uuid ya se usó con un contenido distinto",
        )
    return fila
