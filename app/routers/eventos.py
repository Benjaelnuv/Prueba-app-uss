"""Tiempo real por Server-Sent Events. Autenticado y aislado por local_id.

El cliente envía 'Authorization: Bearer <token>' (no va en la URL para no
guardar tokens en logs). Recibe solo eventos de su local, sin consultar la BD
en bucle: los eventos llegan cuando ocurre un cambio.
"""
import asyncio
import json

from fastapi import APIRouter, Depends, Request
from fastapi.responses import StreamingResponse

from app.dependencias import Principal, requiere_roles

router = APIRouter(prefix="/api", tags=["tiempo-real"])


@router.get("/eventos")
async def eventos(request: Request, p: Principal = Depends(requiere_roles("dueno", "vendedor"))):
    bus = request.app.state.bus
    ping = request.app.state.config.sse_ping_segundos
    cola = bus.suscribir(p.local_id)

    async def flujo():
        try:
            yield b": conectado\n\n"
            while True:
                if await request.is_disconnected():
                    break
                try:
                    evento = await asyncio.wait_for(cola.get(), timeout=ping)
                    datos = json.dumps(evento["datos"], ensure_ascii=False)
                    yield f"event: {evento['tipo']}\ndata: {datos}\n\n".encode("utf-8")
                except TimeoutError:
                    yield b": ping\n\n"  # mantiene viva la conexión; no consulta la BD
        finally:
            bus.cancelar(p.local_id, cola)

    return StreamingResponse(
        flujo(),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"},
    )
