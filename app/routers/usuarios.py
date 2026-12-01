"""Gestión de vendedores por el dueño de SU local: alta, listado y revocación.

Revocación inmediata: la autenticación consulta el estado del usuario en cada request,
así que un vendedor desactivado recibe 403 en su siguiente llamada, aunque su token no haya vencido.
"""
import psycopg
from fastapi import APIRouter, Depends, HTTPException, Request, status
from pydantic import BaseModel, ConfigDict

from app.dependencias import Principal, requiere_roles
from app.schemas import UsuarioIn
from app.seguridad import hashear_password

router = APIRouter(prefix="/api/usuarios", tags=["usuarios"])
solo_dueno = requiere_roles("dueno")


class EstadoVendedorIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    activo: bool


@router.get("")
async def listar_vendedores(request: Request, p: Principal = Depends(solo_dueno)):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT id, email, activo, creado_en FROM usuarios
            WHERE local_id = %s AND rol = 'vendedor' ORDER BY email
            """,
            (p.local_id,),
        )
        return await cursor.fetchall()


@router.patch("/{usuario_id}")
async def cambiar_estado_vendedor(usuario_id: str, body: EstadoVendedorIn, request: Request,
                                  p: Principal = Depends(solo_dueno)):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            UPDATE usuarios SET activo = %s
            WHERE id = %s AND local_id = %s AND rol = 'vendedor'
            RETURNING id, email, activo
            """,
            (body.activo, usuario_id, p.local_id),
        )
        fila = await cursor.fetchone()
    if fila is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Vendedor no encontrado en tu local")
    return fila


@router.post("", status_code=status.HTTP_201_CREATED)
async def crear_vendedor(
    body: UsuarioIn, request: Request, p: Principal = Depends(solo_dueno)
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
