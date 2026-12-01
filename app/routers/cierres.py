"""Cierre de caja diario: cuadre por medio de pago, en el día calendario del local."""
from datetime import date
from decimal import Decimal

import psycopg
from fastapi import APIRouter, Depends, HTTPException, Query, Request, status

from app.dependencias import Principal, requiere_roles
from app.contrato import dinero
from app.schemas import CierreIn
from app.servicios.tiempo import zona_del_local

router = APIRouter(prefix="/api/cierres", tags=["caja"])
solo_dueno = requiere_roles("dueno")
MEDIOS = ("efectivo", "transferencia", "tarjeta")


async def _totales_dia(conn, local_id: str, zona: str, dia: date) -> dict:
    cursor = await conn.execute(
        """
        WITH rango AS (
            SELECT %(d)s::date::timestamp AT TIME ZONE %(z)s AS ini,
                   (%(d)s::date + 1)::timestamp AT TIME ZONE %(z)s AS fin
        ), ventas_dia AS (
            SELECT v.medio_pago, SUM(v.total) AS monto
            FROM ventas v, rango r
            WHERE v.local_id = %(l)s AND v.medio_pago <> 'fiado' AND NOT v.anulada
              AND v.creado_en >= r.ini AND v.creado_en < r.fin
            GROUP BY v.medio_pago
        ), pagos_dia AS (
            SELECT pf.medio_pago, SUM(pf.monto) AS monto
            FROM pagos_fiado pf, rango r
            WHERE pf.local_id = %(l)s AND pf.creado_en >= r.ini AND pf.creado_en < r.fin
            GROUP BY pf.medio_pago
        )
        SELECT medio_pago, monto FROM ventas_dia
        UNION ALL
        SELECT medio_pago, monto FROM pagos_dia
        """,
        {"d": dia, "z": zona, "l": local_id},
    )
    cobrado = {m: Decimal(0) for m in MEDIOS}
    for fila in await cursor.fetchall():
        cobrado[fila["medio_pago"]] += Decimal(fila["monto"])

    cursor = await conn.execute(
        """
        SELECT COUNT(*) AS n FROM ventas
        WHERE local_id = %(l)s AND NOT anulada
          AND creado_en >= %(d)s::date::timestamp AT TIME ZONE %(z)s
          AND creado_en < (%(d)s::date + 1)::timestamp AT TIME ZONE %(z)s
        """,
        {"l": local_id, "d": dia, "z": zona},
    )
    n_ventas = int((await cursor.fetchone())["n"])

    cursor = await conn.execute(
        """
        SELECT COALESCE(SUM(v.total), 0) - COALESCE(SUM(pg.pagado), 0) AS saldo
        FROM ventas v
        LEFT JOIN (SELECT venta_id, SUM(monto) AS pagado FROM pagos_fiado
                   WHERE local_id = %(l)s GROUP BY venta_id) pg ON pg.venta_id = v.id
        WHERE v.local_id = %(l)s AND v.medio_pago = 'fiado' AND NOT v.anulada
          AND v.creado_en < (%(d)s::date + 1)::timestamp AT TIME ZONE %(z)s
        """,
        {"l": local_id, "d": dia, "z": zona},
    )
    fiado_pendiente = dinero((await cursor.fetchone())["saldo"])
    return {"n_ventas": n_ventas, **{m: dinero(v) for m, v in cobrado.items()}, "fiado_pendiente": fiado_pendiente}


@router.post("", status_code=status.HTTP_201_CREATED)
async def cerrar_caja(body: CierreIn, request: Request, p: Principal = Depends(solo_dueno)):
    async with request.app.state.pool.connection() as conn:
        zona = await zona_del_local(conn, p.local_id)
        if body.fecha is None:
            cursor = await conn.execute("SELECT (now() AT TIME ZONE %s)::date AS hoy", (zona,))
            fecha = (await cursor.fetchone())["hoy"]
        else:
            fecha = body.fecha
        async with conn.transaction():
            totales = await _totales_dia(conn, p.local_id, zona, fecha)
            try:
                cursor = await conn.execute(
                    """
                    INSERT INTO cierres_caja (local_id, fecha, efectivo, transferencia, tarjeta, fiado_pendiente)
                    VALUES (%s, %s, %s, %s, %s, %s)
                    RETURNING id, fecha, efectivo, transferencia, tarjeta, fiado_pendiente
                    """,
                    (p.local_id, fecha, totales["efectivo"], totales["transferencia"],
                     totales["tarjeta"], totales["fiado_pendiente"]),
                )
            except psycopg.errors.UniqueViolation:
                raise HTTPException(409, f"La caja del {fecha.isoformat()} ya fue cerrada")
            cierre = await cursor.fetchone()
    return {**cierre, "n_ventas": totales["n_ventas"],
            "total_cobrado_dia": dinero(totales["efectivo"] + totales["transferencia"] + totales["tarjeta"])}


@router.get("")
async def listar_cierres(request: Request, desde: date | None = Query(None), hasta: date | None = Query(None),
                         p: Principal = Depends(solo_dueno)):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT id, fecha, efectivo, transferencia, tarjeta, fiado_pendiente,
                   efectivo + transferencia + tarjeta AS total_cobrado
            FROM cierres_caja
            WHERE local_id = %(l)s AND (%(d)s::date IS NULL OR fecha >= %(d)s)
              AND (%(h)s::date IS NULL OR fecha <= %(h)s)
            ORDER BY fecha DESC
            """,
            {"l": p.local_id, "d": desde, "h": hasta},
        )
        return await cursor.fetchall()
