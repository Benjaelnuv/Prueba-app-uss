"""Operaciones del superadmin: crear locales, activar/suspender y crear dueños."""
from uuid import UUID

import psycopg
from fastapi import APIRouter, Depends, HTTPException, Request, status

from app.dependencias import Principal, requiere_roles
from app.schemas import EstadoLocalIn, LocalIn, UsuarioLocalIn
from app.seguridad import hashear_password

router = APIRouter(prefix="/api/admin", tags=["superadmin"])
solo_superadmin = requiere_roles("superadmin")


@router.post("/locales", status_code=status.HTTP_201_CREATED)
async def crear_local(body: LocalIn, request: Request, _: Principal = Depends(solo_superadmin)):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            "INSERT INTO locales (nombre, zona_horaria, plan) VALUES (%s, %s, %s) RETURNING id, nombre, zona_horaria, estado, plan",
            (body.nombre, body.zona_horaria, body.plan),
        )
        return await cursor.fetchone()


@router.post("/locales/{local_id}/estado")
async def cambiar_estado_local(
    local_id: UUID, body: EstadoLocalIn, request: Request, _: Principal = Depends(solo_superadmin)
):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            "UPDATE locales SET estado = %s WHERE id = %s RETURNING id, nombre, estado",
            (body.estado, local_id),
        )
        fila = await cursor.fetchone()
    if fila is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Local no encontrado")
    return fila


@router.post("/locales/{local_id}/usuarios", status_code=status.HTTP_201_CREATED)
async def crear_usuario_local(
    local_id: UUID, body: UsuarioLocalIn, request: Request, _: Principal = Depends(solo_superadmin)
):
    try:
        async with request.app.state.pool.connection() as conn:
            cursor = await conn.execute(
                """
                INSERT INTO usuarios (local_id, email, password_hash, rol)
                SELECT id, %s, %s, %s FROM locales WHERE id = %s
                RETURNING id, email, rol, local_id
                """,
                (body.email.lower(), hashear_password(body.password), body.rol, local_id),
            )
            fila = await cursor.fetchone()
    except psycopg.errors.UniqueViolation:
        raise HTTPException(status.HTTP_409_CONFLICT, "Ese correo ya está registrado")
    if fila is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Local no encontrado")
    return fila
