"""Contraseñas con Argon2 y tokens JWT (HS256) con expiración."""
import uuid
from datetime import datetime, timedelta, UTC

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError

_hasher = PasswordHasher()
ALGORITMO = "HS256"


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


def leer_token(token: str, secreto: str) -> dict:
    """Lanza jwt.PyJWTError si el token es inválido, alterado o expirado."""
    return jwt.decode(token, secreto, algorithms=[ALGORITMO], options={"require": ["exp", "sub"]})
