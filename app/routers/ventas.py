"""Ventas con idempotencia estricta y descuento atómico de porciones e insumos."""
from pydantic import BaseModel, ConfigDict, Field
from fastapi import APIRouter, Depends, Request, Response, status

from app.dependencias import Principal, requiere_roles
from app.schemas import VentaIn
from app.servicios.anulacion import anular_venta
from app.servicios.ventas import registrar_venta


class AnulacionIn(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)
    motivo: str = Field(min_length=5, max_length=200)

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


@router.post("/{venta_id}/anular")
async def anular(venta_id: int, body: AnulacionIn, request: Request, p: Principal = Depends(requiere_roles("dueno"))):
    """Anula una venta por error. Idempotente: repetirla devuelve el estado actual sin volver a reversar."""
    async with request.app.state.pool.connection() as conn:
        async with conn.transaction():
            venta, ahora, restauracion = await anular_venta(conn, p.local_id, p.usuario_id, venta_id, body.motivo)
    if ahora:
        request.app.state.bus.publicar(p.local_id, "venta.anulada", {"id": venta_id})
    return {
        "venta_id": venta["id"], "anulada": True, "anulada_en": venta["anulada_en"],
        "motivo": venta["motivo_anulacion"], "restaurado": restauracion, "duplicada": not ahora,
    }


@router.get("")
async def listar_ventas(request: Request, p: Principal = Depends(requiere_roles("dueno"))):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT id, client_uuid, medio_pago, estado_pago, cliente_nombre, total, creado_en,
                   anulada, motivo_anulacion, tipo_documento, folio_documento
            FROM ventas WHERE local_id = %s
            ORDER BY creado_en DESC, id DESC LIMIT 100
            """,
            (p.local_id,),
        )
        return await cursor.fetchall()
