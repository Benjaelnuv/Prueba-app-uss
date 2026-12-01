"""Almuerzos del menú. El costo no se expone aquí: es dato financiero del dueño."""
import psycopg
from fastapi import APIRouter, Depends, HTTPException, Request, status

from app.dependencias import Principal, requiere_roles
from app.schemas import AlmuerzoIn

router = APIRouter(prefix="/api/almuerzos", tags=["menu"])


@router.get("")
async def listar_almuerzos(request: Request, p: Principal = Depends(requiere_roles("dueno", "vendedor"))):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT id, nombre, descripcion, precio, porciones_disponibles, activo
            FROM almuerzos WHERE local_id = %s ORDER BY nombre
            """,
            (p.local_id,),
        )
        return await cursor.fetchall()


@router.post("", status_code=status.HTTP_201_CREATED)
async def crear_almuerzo(body: AlmuerzoIn, request: Request, p: Principal = Depends(requiere_roles("dueno"))):
    try:
        async with request.app.state.pool.connection() as conn:
            cursor = await conn.execute(
                """
                INSERT INTO almuerzos (local_id, nombre, descripcion, precio, porciones_disponibles)
                VALUES (%s, %s, %s, %s, %s)
                RETURNING id, nombre, descripcion, precio, porciones_disponibles, activo
                """,
                (p.local_id, body.nombre, body.descripcion, body.precio, body.porciones_disponibles),
            )
            return await cursor.fetchone()
    except psycopg.errors.UniqueViolation:
        raise HTTPException(status.HTTP_409_CONFLICT, "Ya existe un almuerzo con ese nombre")
