"""/api/metricas: indicadores financieros del local. Solo dueño (incluye costos)."""
from datetime import date

from fastapi import APIRouter, Depends, Query, Request

from app.dependencias import Principal, requiere_roles
from app.servicios import metricas as servicio
from app.servicios.tiempo import zona_del_local

router = APIRouter(prefix="/api/metricas", tags=["metricas"])


@router.get("")
async def metricas(
    request: Request,
    periodo: str = Query("mes", pattern="^(dia|semana|mes|trimestre)$"),
    fecha: date | None = Query(None, description="Fecha de referencia (YYYY-MM-DD). Por defecto, hoy en la zona del local."),
    p: Principal = Depends(requiere_roles("dueno")),
):
    async with request.app.state.pool.connection() as conn:
        zona = await zona_del_local(conn, p.local_id)
        if fecha is None:
            cursor = await conn.execute("SELECT (now() AT TIME ZONE %s)::date AS hoy", (zona,))
            fecha = (await cursor.fetchone())["hoy"]
        return await servicio.calcular(conn, p.local_id, periodo, fecha, zona)
