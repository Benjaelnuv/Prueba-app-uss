"""Encargos (reservas): reservan porciones e insumos al crearse; se entregan o cancelan."""
from fastapi import APIRouter, Depends, HTTPException, Request, Response, status

from app.dependencias import Principal, requiere_roles
from app.schemas import EncargoIn, EntregaIn
from app.servicios.ventas import cancelar_encargo, entregar_encargo, registrar_encargo

router = APIRouter(prefix="/api/encargos", tags=["encargos"])
operativos = requiere_roles("dueno", "vendedor")


@router.post("")
async def crear_encargo(body: EncargoIn, request: Request, response: Response,
                        p: Principal = Depends(operativos)):
    async with request.app.state.pool.connection() as conn:
        async with conn.transaction():
            fila, creado, alertas = await registrar_encargo(conn, p.local_id, body)
    response.status_code = status.HTTP_201_CREATED if creado else status.HTTP_200_OK
    bus = request.app.state.bus
    if creado:
        bus.publicar(p.local_id, "encargo.creado", {"id": fila["id"], "cliente_nombre": fila["cliente_nombre"]})
    for alerta in alertas:
        bus.publicar(p.local_id, "stock.bajo", alerta)
    return {**fila, "duplicada": not creado}


@router.get("")
async def listar_encargos(request: Request, estado: str | None = None, p: Principal = Depends(operativos)):
    if estado not in (None, "pendiente", "entregado", "cancelado"):
        raise HTTPException(422, "estado debe ser pendiente, entregado o cancelado")
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT id, cliente_nombre, hora_retiro, modalidad, estado, venta_id, creado_en
            FROM encargos
            WHERE local_id = %s AND (%s::text IS NULL OR estado = %s::text)
            ORDER BY hora_retiro, id
            """,
            (p.local_id, estado, estado),
        )
        return await cursor.fetchall()


@router.post("/{encargo_id}/entregar")
async def entregar(encargo_id: int, body: EntregaIn, request: Request, response: Response,
                   p: Principal = Depends(operativos)):
    async with request.app.state.pool.connection() as conn:
        async with conn.transaction():
            documento = {"tipo_documento": body.tipo_documento, "folio_documento": body.folio_documento,
                         "rut_cliente": body.rut_cliente}
            venta, creada = await entregar_encargo(conn, p.local_id, p.usuario_id, encargo_id, body.medio_pago, documento)
    response.status_code = status.HTTP_200_OK
    if creada:
        request.app.state.bus.publicar(p.local_id, "encargo.actualizado",
                                       {"id": encargo_id, "estado": "entregado"})
    return {"encargo_id": encargo_id, "estado": "entregado", "venta_id": venta["id"],
            "total": venta["total"], "medio_pago": venta["medio_pago"], "duplicada": not creada}


@router.post("/{encargo_id}/cancelar")
async def cancelar(encargo_id: int, request: Request, p: Principal = Depends(operativos)):
    async with request.app.state.pool.connection() as conn:
        async with conn.transaction():
            cambiado = await cancelar_encargo(conn, p.local_id, encargo_id)
    if cambiado:
        request.app.state.bus.publicar(p.local_id, "encargo.actualizado",
                                       {"id": encargo_id, "estado": "cancelado"})
    return {"encargo_id": encargo_id, "estado": "cancelado", "duplicada": not cambiado}
