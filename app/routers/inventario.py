"""Insumos, stock, movimientos (entradas, salidas y mermas) y alertas de stock bajo.
Los costos solo los ve el dueño; el vendedor ve stock disponible."""
import psycopg
from fastapi import APIRouter, Depends, HTTPException, Request, Response, status

from app.dependencias import Principal, requiere_roles
from app.idempotencia import buscar_idempotente, canon_decimal, hash_payload
from app.schemas import InsumoIn, InsumoPatch, MovimientoIn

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


@router.get("/alertas/stock-bajo")
async def alertas_stock_bajo(request: Request, p: Principal = Depends(operativos)):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT id, nombre, unidad, stock, stock_minimo
            FROM insumos WHERE local_id = %s AND stock <= stock_minimo
            ORDER BY (stock_minimo - stock) DESC, nombre
            """,
            (p.local_id,),
        )
        return await cursor.fetchall()


@router.get("/insumos")
async def listar_insumos(request: Request, p: Principal = Depends(solo_dueno)):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute("SELECT * FROM insumos WHERE local_id = %s ORDER BY nombre", (p.local_id,))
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


@router.patch("/insumos/{insumo_id}")
async def editar_insumo(insumo_id: int, body: InsumoPatch, request: Request, p: Principal = Depends(solo_dueno)):
    """Cambiar el costo no altera ventas pasadas: los ítems guardan su costo congelado."""
    campos = body.model_dump(exclude_unset=True)
    if not campos:
        raise HTTPException(422, "Nada que actualizar")
    sets = ", ".join(f"{c} = %s" for c in campos)
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            f"UPDATE insumos SET {sets} WHERE local_id = %s AND id = %s "
            "RETURNING id, nombre, unidad, stock, stock_minimo, costo_unitario",
            (*campos.values(), p.local_id, insumo_id),
        )
        fila = await cursor.fetchone()
    if fila is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Insumo no encontrado")
    return fila


@router.post("/movimientos")
async def registrar_movimiento(body: MovimientoIn, request: Request, response: Response,
                               p: Principal = Depends(operativos)):
    """Entradas (solo dueño), salidas y mermas. Atómico: nunca deja stock negativo."""
    if body.tipo == "entrada" and p.rol != "dueno":
        raise HTTPException(status.HTTP_403_FORBIDDEN, "Solo el dueño registra entradas de mercadería")
    huella = hash_payload({"insumo_id": body.insumo_id, "tipo": body.tipo,
                           "cantidad": canon_decimal(body.cantidad), "nota": body.nota})
    bus = request.app.state.bus
    alerta = None
    async with request.app.state.pool.connection() as conn:
        async with conn.transaction():
            existente = await buscar_idempotente(conn, "movimientos", p.local_id, body.client_uuid, huella)
            if existente:
                response.status_code = status.HTTP_200_OK
                return {"movimiento_id": existente["id"], "duplicado": True}

            cursor = await conn.execute(
                "SELECT costo_unitario FROM insumos WHERE local_id = %s AND id = %s",
                (p.local_id, body.insumo_id),
            )
            insumo = await cursor.fetchone()
            if insumo is None:
                raise HTTPException(status.HTTP_404_NOT_FOUND, "Insumo no encontrado")

            cursor = await conn.execute(
                """
                INSERT INTO movimientos (local_id, client_uuid, insumo_id, tipo, cantidad, costo_total, nota, payload_hash)
                VALUES (%s, %s, %s, %s, %s, %s, %s, %s)
                ON CONFLICT (local_id, client_uuid) DO NOTHING
                RETURNING id
                """,
                (p.local_id, body.client_uuid, body.insumo_id, body.tipo, body.cantidad,
                 body.cantidad * insumo["costo_unitario"], body.nota, huella),
            )
            movimiento = await cursor.fetchone()
            if movimiento is None:  # reintento concurrente
                existente = await buscar_idempotente(conn, "movimientos", p.local_id, body.client_uuid, huella)
                response.status_code = status.HTTP_200_OK
                return {"movimiento_id": existente["id"], "duplicado": True}

            if body.tipo == "entrada":
                cursor = await conn.execute(
                    "UPDATE insumos SET stock = stock + %s WHERE local_id = %s AND id = %s RETURNING nombre, stock, stock_minimo",
                    (body.cantidad, p.local_id, body.insumo_id),
                )
            else:
                cursor = await conn.execute(
                    """
                    UPDATE insumos SET stock = stock - %s
                    WHERE local_id = %s AND id = %s AND stock >= %s
                    RETURNING nombre, stock, stock_minimo
                    """,
                    (body.cantidad, p.local_id, body.insumo_id, body.cantidad),
                )
            fila = await cursor.fetchone()
            if fila is None:
                raise HTTPException(status.HTTP_409_CONFLICT, "Stock insuficiente para esa salida o merma")
            if body.tipo != "entrada" and fila["stock"] <= fila["stock_minimo"]:
                alerta = {"insumo_id": body.insumo_id, "nombre": fila["nombre"],
                          "stock": str(fila["stock"]), "stock_minimo": str(fila["stock_minimo"])}

    response.status_code = status.HTTP_201_CREATED
    if alerta:
        bus.publicar(p.local_id, "stock.bajo", alerta)
    return {"movimiento_id": movimiento["id"], "duplicado": False}
