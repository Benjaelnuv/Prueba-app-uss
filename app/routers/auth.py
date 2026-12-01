from datetime import UTC, datetime, timedelta

from fastapi import APIRouter, HTTPException, Request, status

from app.schemas import LoginIn
from app.seguridad import crear_token, verificar_password
from app.seguridad_http import ip_cliente

router = APIRouter(prefix="/api/auth", tags=["auth"])


@router.post("/login")
async def login(body: LoginIn, request: Request):
    cfg = request.app.state.config
    limitador = request.app.state.limitador
    clave_correo = f"correo:{body.email.lower()}"
    clave_ip = f"ip:{ip_cliente(request, cfg.confiar_proxy)}"
    espera = max(limitador.segundos_bloqueado(clave_correo), limitador.segundos_bloqueado(clave_ip))
    if espera:
        raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS,
                            "Demasiados intentos fallidos. Espere antes de volver a intentar.",
                            headers={"Retry-After": str(espera)})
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
        limitador.registrar_fallo(clave_correo)
        limitador.registrar_fallo(clave_ip, cfg.login_max_por_ip)
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Correo o contraseña incorrectos")
    limitador.limpiar(clave_correo)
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
