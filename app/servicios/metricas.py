"""Métricas financieras por período calendario en la zona horaria del local.

Períodos: dia, semana (lunes-domingo), mes calendario y trimestre (ene-mar, abr-jun, jul-sep, oct-dic).
Comparación: si el período está en curso, se compara con el MISMO tramo transcurrido del
período anterior (WTD/MTD/QTD). Si ya terminó, se compara contra el período anterior completo.
Todo el calendario se calcula en PostgreSQL con AT TIME ZONE (respeta horario de verano).
"""
from datetime import UTC, date, datetime
from decimal import Decimal

from fastapi import HTTPException

from app.contrato import dinero

PERIODOS = ("dia", "semana", "mes", "trimestre")

CALENDARIO_SQL = """
WITH p AS (
    SELECT %(ref)s::date AS ref, %(periodo)s::text AS periodo,
           %(zona)s::text AS zona, %(ahora)s::timestamptz AS ahora
), c AS (
    SELECT p.zona, p.ahora,
           (CASE p.periodo
                WHEN 'dia'       THEN p.ref
                WHEN 'semana'    THEN date_trunc('week', p.ref)::date
                WHEN 'mes'       THEN date_trunc('month', p.ref)::date
                WHEN 'trimestre' THEN date_trunc('quarter', p.ref)::date
            END)::timestamp AS ini,
           (CASE p.periodo
                WHEN 'dia'       THEN interval '1 day'
                WHEN 'semana'    THEN interval '7 days'
                WHEN 'mes'       THEN interval '1 month'
                WHEN 'trimestre' THEN interval '3 months'
            END) AS dur
    FROM p
), w AS (
    SELECT zona, ini, ini + dur AS fin, ini - dur AS ini_prev,
           ahora AT TIME ZONE zona AS ahora_local
    FROM c
), t AS (
    SELECT zona, ini, fin, ini_prev, ahora_local,
           GREATEST(ini, LEAST(ahora_local, fin)) AS corte,
           ahora_local >= fin AS completado
    FROM w
)
SELECT
    (ini AT TIME ZONE zona)   AS inicio_actual,
    (corte AT TIME ZONE zona) AS corte_actual,
    (fin AT TIME ZONE zona)   AS fin_actual,
    (ini_prev AT TIME ZONE zona) AS inicio_anterior,
    (CASE WHEN completado THEN ini
          ELSE LEAST(ini_prev + (corte - ini), ini) END AT TIME ZONE zona) AS corte_anterior,
    completado
FROM t
"""

RESUMEN_SQL = """
WITH v AS (
    SELECT v.id, v.total, v.medio_pago
    FROM ventas v
    WHERE v.local_id = %(local)s AND v.creado_en >= %(ini)s AND v.creado_en < %(fin)s
      AND NOT v.anulada
), costo_ventas AS (
    SELECT COALESCE(SUM(vi.cantidad * vi.costo_unitario), 0) AS costo
    FROM venta_items vi JOIN v ON v.id = vi.venta_id
    WHERE vi.local_id = %(local)s
), mermas AS (
    SELECT COALESCE(SUM(m.costo_total), 0) AS costo FROM movimientos m
    WHERE m.local_id = %(local)s AND m.tipo = 'merma'
      AND m.creado_en >= %(ini)s AND m.creado_en < %(fin)s
), cobros_fiado AS (
    SELECT COALESCE(SUM(pf.monto), 0) AS monto FROM pagos_fiado pf
    WHERE pf.local_id = %(local)s AND pf.creado_en >= %(ini)s AND pf.creado_en < %(fin)s
), fiado_generado AS (
    -- Fiado nuevo en el período (flujo)
    SELECT COALESCE(SUM(total), 0) AS monto FROM v WHERE medio_pago = 'fiado'
), cartera AS (
    -- Cartera pendiente REAL a la fecha de corte (stock): fiados creados hasta el corte
    -- menos los pagos recibidos hasta el corte, sin importar cuándo se generó cada fiado.
    SELECT (SELECT COALESCE(SUM(total), 0) FROM ventas
            WHERE local_id = %(local)s AND medio_pago = 'fiado' AND NOT anulada AND creado_en < %(fin)s)
         - (SELECT COALESCE(SUM(monto), 0) FROM pagos_fiado
            WHERE local_id = %(local)s AND creado_en < %(fin)s) AS saldo
)
SELECT
    (SELECT COUNT(*) FROM v)                                             AS n_ventas,
    (SELECT COALESCE(SUM(total), 0) FROM v)                              AS ingresos,
    (SELECT COALESCE(SUM(total) FILTER (WHERE medio_pago <> 'fiado'), 0) FROM v)
        + (SELECT monto FROM cobros_fiado)                               AS cobrado,
    (SELECT monto FROM fiado_generado)                                   AS fiado_generado,
    (SELECT saldo FROM cartera)                                          AS cartera_pendiente,
    (SELECT costo FROM costo_ventas)                                     AS costo_insumos,
    (SELECT costo FROM mermas)                                           AS costo_mermas
"""

RANKING_SQL = """
SELECT a.id, a.nombre,
       SUM(vi.cantidad)                         AS porciones,
       SUM(vi.cantidad * vi.precio_unitario)    AS ingresos,
       SUM(vi.cantidad * vi.costo_unitario)     AS costo
FROM venta_items vi
JOIN ventas v   ON v.local_id = vi.local_id AND v.id = vi.venta_id
JOIN almuerzos a ON a.local_id = vi.local_id AND a.id = vi.almuerzo_id
WHERE vi.local_id = %(local)s AND v.creado_en >= %(ini)s AND v.creado_en < %(fin)s AND NOT v.anulada
GROUP BY a.id, a.nombre
"""


def _pct(actual: Decimal, anterior: Decimal) -> float | None:
    if not anterior:
        return None
    return float(round((actual - anterior) / abs(anterior) * 100, 1))


def _metricas(fila: dict) -> dict:
    ingresos = dinero(fila["ingresos"])
    costos = dinero(dinero(fila["costo_insumos"]) + dinero(fila["costo_mermas"]))
    ganancia = dinero(ingresos - costos)
    n = int(fila["n_ventas"])
    return {
        "n_ventas": n,
        "ingresos": ingresos,
        "cobrado": dinero(fila["cobrado"]),
        "fiado_generado": dinero(fila["fiado_generado"]),
        "cartera_pendiente": dinero(fila["cartera_pendiente"]),
        "costo_insumos": dinero(fila["costo_insumos"]),
        "costo_mermas": dinero(fila["costo_mermas"]),
        "costos": costos,
        "ganancia_neta": ganancia,
        "margen_pct": float(round(ganancia / ingresos * 100, 1)) if ingresos else None,
        "ticket_promedio": (ingresos / n).quantize(Decimal("0.01")) if n else None,
    }


async def _calendario(conn, zona: str, ref: date, periodo: str) -> dict:
    cursor = await conn.execute(CALENDARIO_SQL, {
        "ref": ref, "periodo": periodo, "zona": zona, "ahora": datetime.now(UTC),
    })
    return await cursor.fetchone()


async def _agregar(conn, local_id: str, ini: datetime, fin: datetime) -> dict:
    cursor = await conn.execute(RESUMEN_SQL, {"local": local_id, "ini": ini, "fin": fin})
    return await cursor.fetchone()


async def calcular(conn, local_id: str, periodo: str, ref: date, zona: str) -> dict:
    if periodo not in PERIODOS:
        raise HTTPException(422, "periodo debe ser dia, semana, mes o trimestre")
    cal = await _calendario(conn, zona, ref, periodo)
    actual = _metricas(await _agregar(conn, local_id, cal["inicio_actual"], cal["corte_actual"]))
    anterior = _metricas(await _agregar(conn, local_id, cal["inicio_anterior"], cal["corte_anterior"]))

    cursor = await conn.execute(RANKING_SQL, {"local": local_id, "ini": cal["inicio_actual"], "fin": cal["corte_actual"]})
    ranking = []
    for f in await cursor.fetchall():
        ingresos, costo = dinero(f["ingresos"]), dinero(f["costo"])
        ganancia = dinero(ingresos - costo)
        ranking.append({
            "almuerzo_id": f["id"], "nombre": f["nombre"], "porciones": int(f["porciones"]),
            "ingresos": ingresos, "costo": costo, "ganancia": ganancia,
            "margen_pct": float(round(ganancia / ingresos * 100, 1)) if ingresos else None,
            "beneficio_costo": float(round(ingresos / costo, 2)) if costo else None,
        })
    ranking.sort(key=lambda r: r["ganancia"], reverse=True)

    return {
        "periodo": periodo,
        "zona_horaria": zona,
        "referencia": ref.isoformat(),
        "en_curso": not cal["completado"],
        "actual": {"inicio": cal["inicio_actual"], "corte": cal["corte_actual"], "fin": cal["fin_actual"]},
        "anterior": {"inicio": cal["inicio_anterior"], "corte": cal["corte_anterior"]},
        "metricas": actual,
        "metricas_anterior": anterior,
        "variacion_pct": {
            "ingresos": _pct(actual["ingresos"], anterior["ingresos"]),
            "ganancia_neta": _pct(actual["ganancia_neta"], anterior["ganancia_neta"]),
            "costos": _pct(actual["costos"], anterior["costos"]),
            "n_ventas": _pct(Decimal(actual["n_ventas"]), Decimal(anterior["n_ventas"])),
        },
        "ranking_rentabilidad": ranking,
    }
