"""Anulación de ventas: reversa de stock sin borrar nada, idempotente y segura ante concurrencia.

Reglas:
- La venta se bloquea (FOR UPDATE). Dos anulaciones simultáneas: una anula, la otra ve "ya anulada".
- Los insumos se restauran con los consumos registrados al vender (una sola vez, porque la
  transición de estado ocurre bajo bloqueo).
- Las porciones del menú se restauran solo si la venta es del día actual del local; si no, no se
  inflan los cupos de hoy por anular una venta de otro día.
- Se rechaza (409) si: la venta viene de un encargo, la caja de ese día ya está cerrada, o es un
  fiado con abonos registrados.
Orden de bloqueo: venta, porciones (por id), insumos (por id), igual que en la reserva de stock.
"""
from fastapi import HTTPException, status

from app.servicios.tiempo import zona_del_local


async def anular_venta(conn, local_id: str, usuario_id: str, venta_id: int, motivo: str) -> tuple[dict, bool, dict]:
    """Devuelve (venta, anulada_ahora, restauracion). anulada_ahora=False si ya estaba anulada."""
    cursor = await conn.execute(
        "SELECT id, total, medio_pago, anulada, anulada_en, motivo_anulacion, creado_en "
        "FROM ventas WHERE local_id = %s AND id = %s FOR UPDATE",
        (local_id, venta_id),
    )
    venta = await cursor.fetchone()
    if venta is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Venta no encontrada")
    if venta["anulada"]:
        return venta, False, {"porciones": False, "insumos": 0}

    zona = await zona_del_local(conn, local_id)
    cursor = await conn.execute(
        "SELECT (%s::timestamptz AT TIME ZONE %s)::date AS dia, (now() AT TIME ZONE %s)::date AS hoy",
        (venta["creado_en"], zona, zona),
    )
    fechas = await cursor.fetchone()

    cursor = await conn.execute("SELECT 1 FROM encargos WHERE local_id = %s AND venta_id = %s", (local_id, venta_id))
    if await cursor.fetchone():
        raise HTTPException(status.HTTP_409_CONFLICT,
                            "Esta venta viene de un encargo entregado: no se puede anular desde aquí")

    cursor = await conn.execute("SELECT 1 FROM cierres_caja WHERE local_id = %s AND fecha = %s",
                                (local_id, fechas["dia"]))
    if await cursor.fetchone():
        raise HTTPException(status.HTTP_409_CONFLICT,
                            f"La caja del {fechas['dia'].isoformat()} ya está cerrada: la venta no se puede anular")

    if venta["medio_pago"] == "fiado":
        cursor = await conn.execute(
            "SELECT COALESCE(SUM(monto), 0) AS abonos, COUNT(*) AS n FROM pagos_fiado "
            "WHERE local_id = %s AND venta_id = %s", (local_id, venta_id))
        pagos = await cursor.fetchone()
        if pagos["n"] > 0:
            raise HTTPException(status.HTTP_409_CONFLICT,
                                f"El fiado ya tiene {pagos['n']} abono(s) registrado(s) por {pagos['abonos']}: "
                                "no se anula para no alterar pagos ya cobrados")

    restaurar_porciones = fechas["dia"] == fechas["hoy"]
    restauracion = {"porciones": False, "insumos": 0}

    if restaurar_porciones:
        cursor = await conn.execute(
            "SELECT almuerzo_id, SUM(cantidad) AS n FROM venta_items WHERE local_id = %s AND venta_id = %s "
            "GROUP BY almuerzo_id ORDER BY almuerzo_id", (local_id, venta_id))
        for item in await cursor.fetchall():
            await conn.execute(
                "UPDATE almuerzos SET porciones_disponibles = porciones_disponibles + %s "
                "WHERE local_id = %s AND id = %s", (item["n"], local_id, item["almuerzo_id"]))
        restauracion["porciones"] = True

    cursor = await conn.execute(
        "SELECT insumo_id, SUM(cantidad) AS n FROM consumos WHERE local_id = %s AND venta_id = %s "
        "GROUP BY insumo_id ORDER BY insumo_id", (local_id, venta_id))
    consumos = await cursor.fetchall()
    for c in consumos:
        await conn.execute(
            "UPDATE insumos SET stock = stock + %s WHERE local_id = %s AND id = %s",
            (c["n"], local_id, c["insumo_id"]))
    restauracion["insumos"] = len(consumos)

    cursor = await conn.execute(
        """
        UPDATE ventas SET anulada = true, anulada_en = now(), anulada_por = %s, motivo_anulacion = %s
        WHERE local_id = %s AND id = %s
        RETURNING id, total, medio_pago, anulada, anulada_en, motivo_anulacion, creado_en
        """,
        (usuario_id, motivo, local_id, venta_id),
    )
    return await cursor.fetchone(), True, restauracion
