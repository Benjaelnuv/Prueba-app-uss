"""Autenticación, roles y aislamiento multitenant.

Reglas:
- local_id sale SIEMPRE del token JWT, nunca del body ni de query params.
- En cada request se revalida en BD: usuario activo, local activo y coincidencia de local_id.
"""
import uuid
from dataclasses import dataclass
from typing import Callable

import jwt
from fastapi import Depends, HTTPException, Request, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from app.seguridad import leer_token

_bearer = HTTPBearer(auto_error=False)


@dataclass(frozen=True)
class Principal:
    usuario_id: str
    local_id: str | None
    rol: str


async def principal_actual(
    request: Request,
    credenciales: HTTPAuthorizationCredentials | None = Depends(_bearer),
) -> Principal:
    no_autorizado = HTTPException(
        status_code=status.HTTP_401_UNAUTHORIZED,
        detail="Token inválido o ausente",
        headers={"WWW-Authenticate": "Bearer"},
    )
    if credenciales is None:
        raise no_autorizado
    try:
        datos = leer_token(credenciales.credentials, request.app.state.config.secretos_validos())
        usuario_id = str(uuid.UUID(datos["sub"]))
    except (jwt.PyJWTError, ValueError, KeyError):
        raise no_autorizado

    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT u.id, u.local_id, u.rol, u.activo, l.estado AS local_estado
            FROM usuarios u
            LEFT JOIN locales l ON l.id = u.local_id
            WHERE u.id = %s
            """,
            (usuario_id,),
        )
        fila = await cursor.fetchone()

    if fila is None:
        raise no_autorizado
    if not fila["activo"]:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "Usuario desactivado")
    if fila["rol"] != "superadmin":
        if fila["local_estado"] != "activo":
            raise HTTPException(status.HTTP_403_FORBIDDEN, "El local está suspendido")
        # El local del token debe coincidir con el local real del usuario.
        if str(fila["local_id"]) != datos.get("local_id"):
            raise no_autorizado

    return Principal(
        usuario_id=str(fila["id"]),
        local_id=str(fila["local_id"]) if fila["local_id"] else None,
        rol=fila["rol"],  # el rol se toma de la BD: revocar un rol surte efecto de inmediato
    )


def requiere_roles(*roles: str) -> Callable:
    async def dependencia(principal: Principal = Depends(principal_actual)) -> Principal:
        if principal.rol not in roles:
            raise HTTPException(status.HTTP_403_FORBIDDEN, "Permiso insuficiente para esta acción")
        return principal

    return dependencia
