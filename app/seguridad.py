"""Contraseñas con Argon2 y tokens JWT (HS256) con expiración y rotación de clave."""
import os
import uuid
from datetime import UTC, datetime, timedelta

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError

ALGORITMO = "HS256"


def _crear_hasher() -> PasswordHasher:
    """Perfil Argon2 por entorno. 'pruebas' reduce el costo SOLO para la suite (ARGON2_PERFIL=pruebas)."""
    if os.environ.get("ARGON2_PERFIL", "produccion") == "pruebas":
        return PasswordHasher(time_cost=1, memory_cost=8, parallelism=1)
    return PasswordHasher()


_hasher = _crear_hasher()


def hashear_password(password: str) -> str:
    return _hasher.hash(password)


def verificar_password(password_hash: str, password: str) -> bool:
    try:
        return _hasher.verify(password_hash, password)
    except (VerificationError, InvalidHashError):
        return False


def crear_token(usuario_id: str, local_id: str | None, rol: str, secreto: str, minutos: int) -> str:
    ahora = datetime.now(UTC)
    payload = {
        "sub": str(usuario_id),
        "local_id": str(local_id) if local_id else None,
        "rol": rol,
        "iat": ahora,
        "exp": ahora + timedelta(minutes=minutos),
        "jti": str(uuid.uuid4()),
    }
    return jwt.encode(payload, secreto, algorithm=ALGORITMO)


def leer_token(token: str, secretos: str | list[str]) -> dict:
    """Verifica con cualquiera de los secretos válidos (rotación). Lanza jwt.PyJWTError si ninguno sirve."""
    lista = [secretos] if isinstance(secretos, str) else list(secretos)
    ultimo_error: jwt.PyJWTError | None = None
    for secreto in lista:
        try:
            return jwt.decode(token, secreto, algorithms=[ALGORITMO], options={"require": ["exp", "sub"]})
        except jwt.PyJWTError as e:
            ultimo_error = e
    raise ultimo_error or jwt.InvalidTokenError("token inválido")
