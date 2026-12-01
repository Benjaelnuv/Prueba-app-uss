"""Ventas con idempotencia: el mismo client_uuid nunca crea dos ventas."""
import psycopg
from fastapi import APIRouter, Depends, HTTPException, Request, Response, status

from app.dependencias import Principal, requiere_roles
from app.schemas import VentaIn

router = APIRouter(prefix="/api/ventas", tags=["ventas"])
operativos = requiere_roles("dueno", "vendedor")

SQL_EXISTENTE = """
SELECT id, total, medio_pago, creado_en FROM ventas
WHERE local_id = %s AND client_uuid = %s
"""


async def _registrar_venta(conn, p: Principal, body: VentaIn, estado_pago: str):
    """Devuelve (fila, creada). creada=False si ya existía esa venta (reintento offline)."""
    cursor = await conn.execute(SQL_EXISTENTE, (p.local_id, body.client_uuid))
    existente = await cursor.fetchone()
    if existente:
        return existente, False

    ids = sorted({item.almuerzo_id for item in body.items})
    cursor = await conn.execute(
        "SELECT id, precio, activo FROM almuerzos WHERE local_id = %s AND id = ANY(%s)",
        (p.local_id, ids),
    )
    catalogo = {fila["id"]: fila for fila in await cursor.fetchall()}
    for almuerzo_id in ids:
        if almuerzo_id not in catalogo or not catalogo[almuerzo_id]["activo"]:
            raise HTTPException(422,
                                f"El almuerzo {almuerzo_id} no está disponible en tu local")

    total = sum(catalogo[i.almuerzo_id]["precio"] * i.cantidad for i in body.items)
    cursor = await conn.execute(
        """
        INSERT INTO ventas (local_id, client_uuid, vendedor_id, medio_pago, estado_pago, cliente_nombre, total)
        VALUES (%s, %s, %s, %s, %s, %s, %s)
        ON CONFLICT (local_id, client_uuid) DO NOTHING
        RETURNING id, total, medio_pago, creado_en
        """,
        (p.local_id, body.client_uuid, p.usuario_id, body.medio_pago, estado_pago,
         body.cliente_nombre, total),
    )
    fila = await cursor.fetchone()
    if fila is None:  # otra petición idéntica llegó en paralelo
        cursor = await conn.execute(SQL_EXISTENTE, (p.local_id, body.client_uuid))
        return await cursor.fetchone(), False

    for item in body.items:
        await conn.execute(
            """
            INSERT INTO venta_items (local_id, venta_id, almuerzo_id, cantidad, precio_unitario)
            VALUES (%s, %s, %s, %s, %s)
            """,
            (p.local_id, fila["id"], item.almuerzo_id, item.cantidad,
             catalogo[item.almuerzo_id]["precio"]),
        )
    return fila, True


@router.post("")
async def crear_venta(body: VentaIn, request: Request, response: Response,
                      p: Principal = Depends(operativos)):
    estado_pago = "pendiente" if body.medio_pago == "fiado" else "pagado"
    async with request.app.state.pool.connection() as conn:
        async with conn.transaction():
            fila, creada = await _registrar_venta(conn, p, body, estado_pago)

    response.status_code = status.HTTP_201_CREATED if creada else status.HTTP_200_OK
    if creada:
        request.app.state.bus.publicar(p.local_id, "venta.creada", {
            "id": fila["id"],
            "total": str(fila["total"]),
            "medio_pago": fila["medio_pago"],
            "creado_en": fila["creado_en"].isoformat(),
        })
    return {"id": fila["id"], "total": fila["total"], "medio_pago": fila["medio_pago"],
            "creado_en": fila["creado_en"], "duplicada": not creada}


@router.get("")
async def listar_ventas(request: Request, p: Principal = Depends(requiere_roles("dueno"))):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT id, client_uuid, medio_pago, estado_pago, cliente_nombre, total, creado_en
            FROM ventas WHERE local_id = %s
            ORDER BY creado_en DESC, id DESC LIMIT 100
            """,
            (p.local_id,),
        )
        return await cursor.fetchall()
