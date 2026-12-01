"""Ventas, encargos (reservas) y su entrega o cancelación.

Reglas:
- Cada operación es una transacción: o se registra todo (venta, consumos, ítems) o nada.
- Los precios y costos se congelan en los ítems al momento de la operación.
"""
from datetime import UTC
from decimal import Decimal

from fastapi import HTTPException

from app.idempotencia import buscar_idempotente, hash_payload
from app.servicios import stock
from app.tributario import desglose_iva


def _cantidades(items) -> dict[int, int]:
    agregado: dict[int, int] = {}
    for item in items:
        agregado[item.almuerzo_id] = agregado.get(item.almuerzo_id, 0) + item.cantidad
    return agregado


def _payload_items(cantidades: dict[int, int]) -> list[list[int]]:
    return [[almuerzo_id, cantidades[almuerzo_id]] for almuerzo_id in sorted(cantidades)]


async def _catalogo(conn, local_id: str, almuerzo_ids: list[int]) -> dict[int, dict]:
    cursor = await conn.execute(
        "SELECT id, nombre, precio, activo FROM almuerzos WHERE local_id = %s AND id = ANY(%s)",
        (local_id, almuerzo_ids),
    )
    catalogo = {fila["id"]: fila for fila in await cursor.fetchall()}
    for almuerzo_id in almuerzo_ids:
        if almuerzo_id not in catalogo or not catalogo[almuerzo_id]["activo"]:
            raise HTTPException(422, f"El almuerzo {almuerzo_id} no está disponible en tu local")
    return catalogo


# ---------------------------------------------------------------- ventas

async def registrar_venta(conn, local_id: str, vendedor_id: str, body):
    """Devuelve (fila, creada, alertas). creada=False si era un reintento idéntico."""
    cantidades = _cantidades(body.items)
    contenido = {
        "medio_pago": body.medio_pago,
        "cliente_nombre": body.cliente_nombre,
        "items": _payload_items(cantidades),
    }
    # Compatibilidad: los campos tributarios solo entran en la huella si no son los por defecto.
    # Así un reintento de una venta anterior a la Fase 5 no se confunde con un conflicto 409.
    if body.campos_tributarios_no_default():
        contenido["tributario"] = [body.tipo_documento, body.folio_documento, body.rut_cliente]
    huella = hash_payload(contenido)
    existente = await buscar_idempotente(conn, "ventas", local_id, body.client_uuid, huella)
    if existente:
        return existente, False, []

    catalogo = await _catalogo(conn, local_id, sorted(cantidades))
    total = sum(catalogo[a]["precio"] * c for a, c in cantidades.items())
    estado_pago = "pendiente" if body.medio_pago == "fiado" else "pagado"
    neto, iva = desglose_iva(total)

    cursor = await conn.execute(
        """
        INSERT INTO ventas (local_id, client_uuid, vendedor_id, medio_pago, estado_pago,
                            cliente_nombre, total, payload_hash,
                            tipo_documento, folio_documento, rut_cliente, neto, iva)
        VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
        ON CONFLICT (local_id, client_uuid) DO NOTHING
        RETURNING id, total, medio_pago, creado_en
        """,
        (local_id, body.client_uuid, vendedor_id, body.medio_pago, estado_pago,
         body.cliente_nombre, total, huella, body.tipo_documento, body.folio_documento,
         body.rut_cliente, neto, iva),
    )
    fila = await cursor.fetchone()
    if fila is None:  # reintento concurrente: se compara contra el original
        return await buscar_idempotente(conn, "ventas", local_id, body.client_uuid, huella), False, []

    costos, alertas = await stock.reservar(conn, local_id, cantidades, {"venta_id": fila["id"]})
    for almuerzo_id, cantidad in cantidades.items():
        await conn.execute(
            """
            INSERT INTO venta_items (local_id, venta_id, almuerzo_id, cantidad, precio_unitario, costo_unitario)
            VALUES (%s, %s, %s, %s, %s, %s)
            """,
            (local_id, fila["id"], almuerzo_id, cantidad,
             catalogo[almuerzo_id]["precio"], costos.get(almuerzo_id, Decimal(0))),
        )
    return fila, True, alertas


# ---------------------------------------------------------------- encargos

async def registrar_encargo(conn, local_id: str, body):
    """Reserva porciones e insumos y deja el encargo pendiente. Devuelve (fila, creado, alertas)."""
    cantidades = _cantidades(body.items)
    huella = hash_payload({
        "cliente_nombre": body.cliente_nombre,
        "hora_retiro": body.hora_retiro.astimezone(UTC).isoformat(timespec="seconds"),
        "modalidad": body.modalidad,
        "items": _payload_items(cantidades),
    })
    existente = await buscar_idempotente(conn, "encargos", local_id, body.client_uuid, huella)
    if existente:
        return existente, False, []

    catalogo = await _catalogo(conn, local_id, sorted(cantidades))
    cursor = await conn.execute(
        """
        INSERT INTO encargos (local_id, client_uuid, cliente_nombre, hora_retiro, modalidad, payload_hash)
        VALUES (%s, %s, %s, %s, %s, %s)
        ON CONFLICT (local_id, client_uuid) DO NOTHING
        RETURNING id, cliente_nombre, hora_retiro, modalidad, estado, creado_en
        """,
        (local_id, body.client_uuid, body.cliente_nombre, body.hora_retiro, body.modalidad, huella),
    )
    fila = await cursor.fetchone()
    if fila is None:
        return await buscar_idempotente(conn, "encargos", local_id, body.client_uuid, huella), False, []

    costos, alertas = await stock.reservar(conn, local_id, cantidades, {"encargo_id": fila["id"]})
    for almuerzo_id, cantidad in cantidades.items():
        await conn.execute(
            """
            INSERT INTO encargo_items (local_id, encargo_id, almuerzo_id, cantidad, precio_unitario, costo_unitario)
            VALUES (%s, %s, %s, %s, %s, %s)
            """,
            (local_id, fila["id"], almuerzo_id, cantidad,
             catalogo[almuerzo_id]["precio"], costos.get(almuerzo_id, Decimal(0))),
        )
    return fila, True, alertas


async def _bloquear_encargo(conn, local_id: str, encargo_id: int):
    """Bloquea la fila del encargo (FOR UPDATE) para serializar transiciones concurrentes."""
    cursor = await conn.execute(
        "SELECT * FROM encargos WHERE local_id = %s AND id = %s FOR UPDATE",
        (local_id, encargo_id),
    )
    fila = await cursor.fetchone()
    if fila is None:
        raise HTTPException(404, "Encargo no encontrado")
    return fila


async def entregar_encargo(conn, local_id: str, vendedor_id: str, encargo_id: int, medio_pago: str,
                           documento: dict | None = None):
    """Convierte el encargo en venta. Devuelve (venta, creada).

    Idempotente por estado: si ya fue entregado, devuelve la venta original (creada=False)
    sin cobrar de nuevo. Las porciones ya estaban reservadas: no se descuentan otra vez.
    """
    encargo = await _bloquear_encargo(conn, local_id, encargo_id)
    if encargo["estado"] == "entregado":
        cursor = await conn.execute(
            "SELECT id, total, medio_pago, creado_en FROM ventas WHERE local_id = %s AND id = %s",
            (local_id, encargo["venta_id"]),
        )
        return await cursor.fetchone(), False
    if encargo["estado"] == "cancelado":
        raise HTTPException(409, "No se puede entregar un encargo cancelado")

    cursor = await conn.execute(
        "SELECT almuerzo_id, cantidad, precio_unitario, costo_unitario FROM encargo_items WHERE local_id = %s AND encargo_id = %s",
        (local_id, encargo_id),
    )
    items = await cursor.fetchall()
    total = sum(i["precio_unitario"] * i["cantidad"] for i in items)
    estado_pago = "pendiente" if medio_pago == "fiado" else "pagado"
    doc = documento or {}
    neto, iva = desglose_iva(total)
    cursor = await conn.execute(
        """
        INSERT INTO ventas (local_id, client_uuid, vendedor_id, medio_pago, estado_pago, cliente_nombre, total,
                            tipo_documento, folio_documento, rut_cliente, neto, iva)
        VALUES (%s, gen_random_uuid(), %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
        RETURNING id, total, medio_pago, creado_en
        """,
        (local_id, vendedor_id, medio_pago, estado_pago, encargo["cliente_nombre"], total,
         doc.get("tipo_documento", "interno"), doc.get("folio_documento"), doc.get("rut_cliente"), neto, iva),
    )
    venta = await cursor.fetchone()
    for i in items:
        await conn.execute(
            """
            INSERT INTO venta_items (local_id, venta_id, almuerzo_id, cantidad, precio_unitario, costo_unitario)
            VALUES (%s, %s, %s, %s, %s, %s)
            """,
            (local_id, venta["id"], i["almuerzo_id"], i["cantidad"], i["precio_unitario"], i["costo_unitario"]),
        )
    await conn.execute(
        "UPDATE encargos SET estado = 'entregado', venta_id = %s WHERE local_id = %s AND id = %s",
        (venta["id"], local_id, encargo_id),
    )
    return venta, True


async def cancelar_encargo(conn, local_id: str, encargo_id: int) -> bool:
    """Cancela y devuelve la reserva. Devuelve True si cambió de estado, False si ya estaba cancelado.
    Un encargo entregado no se puede cancelar (409)."""
    encargo = await _bloquear_encargo(conn, local_id, encargo_id)
    if encargo["estado"] == "cancelado":
        return False
    if encargo["estado"] == "entregado":
        raise HTTPException(409, "No se puede cancelar un encargo ya entregado")
    cursor = await conn.execute(
        "SELECT almuerzo_id, cantidad FROM encargo_items WHERE local_id = %s AND encargo_id = %s",
        (local_id, encargo_id),
    )
    cantidades: dict[int, int] = {}
    for fila in await cursor.fetchall():
        cantidades[fila["almuerzo_id"]] = cantidades.get(fila["almuerzo_id"], 0) + fila["cantidad"]
    await stock.devolver_encargo(conn, local_id, encargo_id, cantidades)
    await conn.execute(
        "UPDATE encargos SET estado = 'cancelado' WHERE local_id = %s AND id = %s",
        (local_id, encargo_id),
    )
    return True
