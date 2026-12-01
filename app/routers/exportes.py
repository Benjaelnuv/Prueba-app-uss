"""Exportación CSV para el dueño. Fechas en el calendario del local."""
import csv
import io
from datetime import date

from fastapi import APIRouter, Depends, HTTPException, Query, Request
from fastapi.responses import Response

from app.dependencias import Principal, requiere_roles
from app.servicios.tiempo import zona_del_local

router = APIRouter(prefix="/api/exportes", tags=["exportes"])
solo_dueno = requiere_roles("dueno")
MAX_DIAS = 366
PREFIJOS_PELIGROSOS = ("=", "+", "-", "@", "\t", "\r")


def _celda(valor):
    """Evita inyección de fórmulas en Excel/LibreOffice."""
    if isinstance(valor, str) and valor.startswith(PREFIJOS_PELIGROSOS):
        return "'" + valor
    return valor


def _csv(encabezados: list[str], filas: list[dict]) -> str:
    salida = io.StringIO()
    escritor = csv.writer(salida)
    escritor.writerow(encabezados)
    for fila in filas:
        escritor.writerow([_celda(fila[h]) for h in encabezados])
    return salida.getvalue()


def _rango(desde: date | None, hasta: date | None) -> tuple[date, date]:
    if desde is None or hasta is None:
        raise HTTPException(422, "Indique desde y hasta (YYYY-MM-DD)")
    if hasta < desde:
        raise HTTPException(422, "hasta debe ser igual o posterior a desde")
    if (hasta - desde).days > MAX_DIAS:
        raise HTTPException(422, f"El rango máximo es de {MAX_DIAS} días")
    return desde, hasta


def _respuesta(contenido: str, nombre: str) -> Response:
    return Response(
        content=contenido.encode("utf-8-sig"),  # BOM: Excel abre bien las tildes
        media_type="text/csv",
        headers={"Content-Disposition": f'attachment; filename="{nombre}"'},
    )


@router.get("/ventas.csv")
async def exportar_ventas(request: Request, desde: date = Query(...), hasta: date = Query(...),
                          p: Principal = Depends(solo_dueno)):
    desde, hasta = _rango(desde, hasta)
    async with request.app.state.pool.connection() as conn:
        zona = await zona_del_local(conn, p.local_id)
        cursor = await conn.execute(
            """
            SELECT v.id,
                   to_char(v.creado_en AT TIME ZONE %(z)s, 'YYYY-MM-DD') AS fecha,
                   to_char(v.creado_en AT TIME ZONE %(z)s, 'HH24:MI') AS hora,
                   v.medio_pago, v.estado_pago, v.cliente_nombre, v.total,
                   v.tipo_documento, v.folio_documento, v.rut_cliente, v.neto, v.iva
            FROM ventas v
            WHERE v.local_id = %(l)s AND NOT v.anulada
              AND v.creado_en >= %(d)s::date::timestamp AT TIME ZONE %(z)s
              AND v.creado_en < (%(h)s::date + 1)::timestamp AT TIME ZONE %(z)s
            ORDER BY v.creado_en, v.id
            """,
            {"l": p.local_id, "d": desde, "h": hasta, "z": zona},
        )
        filas = await cursor.fetchall()
    cabeceras = ["id", "fecha", "hora", "medio_pago", "estado_pago", "cliente_nombre", "total",
                 "tipo_documento", "folio_documento", "rut_cliente", "neto", "iva"]
    return _respuesta(_csv(cabeceras, filas), f"ventas_{desde}_{hasta}.csv")


@router.get("/movimientos.csv")
async def exportar_movimientos(request: Request, desde: date = Query(...), hasta: date = Query(...),
                               p: Principal = Depends(solo_dueno)):
    desde, hasta = _rango(desde, hasta)
    async with request.app.state.pool.connection() as conn:
        zona = await zona_del_local(conn, p.local_id)
        cursor = await conn.execute(
            """
            SELECT m.id,
                   to_char(m.creado_en AT TIME ZONE %(z)s, 'YYYY-MM-DD') AS fecha,
                   i.nombre AS insumo, m.tipo, m.cantidad, m.costo_total, m.nota
            FROM movimientos m
            JOIN insumos i ON i.local_id = m.local_id AND i.id = m.insumo_id
            WHERE m.local_id = %(l)s
              AND m.creado_en >= %(d)s::date::timestamp AT TIME ZONE %(z)s
              AND m.creado_en < (%(h)s::date + 1)::timestamp AT TIME ZONE %(z)s
            ORDER BY m.creado_en, m.id
            """,
            {"l": p.local_id, "d": desde, "h": hasta, "z": zona},
        )
        filas = await cursor.fetchall()
    cabeceras = ["id", "fecha", "insumo", "tipo", "cantidad", "costo_total", "nota"]
    return _respuesta(_csv(cabeceras, filas), f"movimientos_{desde}_{hasta}.csv")
