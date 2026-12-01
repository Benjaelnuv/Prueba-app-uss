from datetime import UTC, datetime, timedelta

from fastapi import APIRouter, HTTPException, Request, status

from app.schemas import LoginIn
from app.seguridad import crear_token, verificar_password

router = APIRouter(prefix="/api/auth", tags=["auth"])


@router.post("/login")
async def login(body: LoginIn, request: Request):
    cfg = request.app.state.config
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT u.id, u.local_id, u.rol, u.password_hash, u.activo, l.estado AS local_estado
            FROM usuarios u
            LEFT JOIN locales l ON l.id = u.local_id
            WHERE u.email = %s
            """,
            (body.email.lower(),),
        )
        fila = await cursor.fetchone()

    if fila is None or not verificar_password(fila["password_hash"], body.password):
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Correo o contraseña incorrectos")
    if not fila["activo"]:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "Usuario desactivado")
    if fila["rol"] != "superadmin" and fila["local_estado"] != "activo":
        raise HTTPException(status.HTTP_403_FORBIDDEN, "El local está suspendido")

    local_id = str(fila["local_id"]) if fila["local_id"] else None
    token = crear_token(str(fila["id"]), local_id, fila["rol"], cfg.jwt_secret, cfg.jwt_minutos)
    expira = datetime.now(UTC) + timedelta(minutes=cfg.jwt_minutos)
    return {
        "access_token": token,
        "token_type": "bearer",
        "expira_en": expira.isoformat(),
        "rol": fila["rol"],
        "local_id": local_id,
        "usuario_id": str(fila["id"]),
    }
