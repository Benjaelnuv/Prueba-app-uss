"""Insumos. Los costos solo los ve el dueño; el vendedor ve stock disponible."""
import psycopg
from fastapi import APIRouter, Depends, HTTPException, Request, status

from app.dependencias import Principal, requiere_roles
from app.schemas import InsumoIn

router = APIRouter(prefix="/api", tags=["inventario"])
operativos = requiere_roles("dueno", "vendedor")
solo_dueno = requiere_roles("dueno")


@router.get("/stock")
async def ver_stock(request: Request, p: Principal = Depends(operativos)):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT id, nombre, unidad, stock, stock_minimo, (stock <= stock_minimo) AS bajo_minimo
            FROM insumos WHERE local_id = %s ORDER BY nombre
            """,
            (p.local_id,),
        )
        return await cursor.fetchall()


@router.get("/insumos")
async def listar_insumos(request: Request, p: Principal = Depends(solo_dueno)):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            "SELECT * FROM insumos WHERE local_id = %s ORDER BY nombre",
            (p.local_id,),
        )
        return await cursor.fetchall()


@router.post("/insumos", status_code=status.HTTP_201_CREATED)
async def crear_insumo(body: InsumoIn, request: Request, p: Principal = Depends(solo_dueno)):
    try:
        async with request.app.state.pool.connection() as conn:
            cursor = await conn.execute(
                """
                INSERT INTO insumos (local_id, nombre, unidad, stock, stock_minimo, costo_unitario)
                VALUES (%s, %s, %s, %s, %s, %s)
                RETURNING id, nombre, unidad, stock, stock_minimo, costo_unitario
                """,
                (p.local_id, body.nombre, body.unidad, body.stock, body.stock_minimo, body.costo_unitario),
            )
            return await cursor.fetchone()
    except psycopg.errors.UniqueViolation:
        raise HTTPException(status.HTTP_409_CONFLICT, "Ya existe un insumo con ese nombre")
