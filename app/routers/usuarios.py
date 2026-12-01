"""El dueño crea cuentas de vendedor dentro de SU local (el local sale del token)."""
import psycopg
from fastapi import APIRouter, Depends, HTTPException, Request, status

from app.dependencias import Principal, requiere_roles
from app.schemas import UsuarioIn
from app.seguridad import hashear_password

router = APIRouter(prefix="/api/usuarios", tags=["usuarios"])


@router.post("", status_code=status.HTTP_201_CREATED)
async def crear_vendedor(
    body: UsuarioIn, request: Request, p: Principal = Depends(requiere_roles("dueno"))
):
    try:
        async with request.app.state.pool.connection() as conn:
            cursor = await conn.execute(
                """
                INSERT INTO usuarios (local_id, email, password_hash, rol)
                VALUES (%s, %s, %s, 'vendedor')
                RETURNING id, email, rol, local_id
                """,
                (p.local_id, body.email.lower(), hashear_password(body.password)),
            )
            return await cursor.fetchone()
    except psycopg.errors.UniqueViolation:
        raise HTTPException(status.HTTP_409_CONFLICT, "Ese correo ya está registrado")
