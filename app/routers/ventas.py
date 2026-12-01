"""Ventas con idempotencia estricta y descuento atómico de porciones e insumos."""
from fastapi import APIRouter, Depends, Request, Response, status

from app.dependencias import Principal, requiere_roles
from app.schemas import VentaIn
from app.servicios.ventas import registrar_venta

router = APIRouter(prefix="/api/ventas", tags=["ventas"])
operativos = requiere_roles("dueno", "vendedor")


@router.post("")
async def crear_venta(body: VentaIn, request: Request, response: Response,
                      p: Principal = Depends(operativos)):
    async with request.app.state.pool.connection() as conn:
        async with conn.transaction():
            fila, creada, alertas = await registrar_venta(conn, p.local_id, p.usuario_id, body)

    response.status_code = status.HTTP_201_CREATED if creada else status.HTTP_200_OK
    bus = request.app.state.bus
    if creada:
        bus.publicar(p.local_id, "venta.creada", {
            "id": fila["id"], "total": str(fila["total"]),
            "medio_pago": fila["medio_pago"], "creado_en": fila["creado_en"].isoformat(),
        })
    for alerta in alertas:
        bus.publicar(p.local_id, "stock.bajo", alerta)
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
