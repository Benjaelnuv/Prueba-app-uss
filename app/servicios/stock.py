"""Descuento y devolución atómicos de porciones e insumos.

Orden de bloqueo fijo (porciones por id, luego insumos por id) para evitar deadlocks.
Cada UPDATE lleva la condición de disponibilidad dentro del WHERE: PostgreSQL re-evalúa
la fila bloqueada, así que dos ventas simultáneas nunca dejan stock negativo.
"""
from collections import defaultdict
from decimal import Decimal

from fastapi import HTTPException, status

ORIGENES = {"venta_id", "encargo_id"}


async def _nombre_almuerzo(conn, local_id: str, almuerzo_id: int) -> str:
    cursor = await conn.execute("SELECT nombre FROM almuerzos WHERE local_id = %s AND id = %s", (local_id, almuerzo_id))
    fila = await cursor.fetchone()
    return fila["nombre"] if fila else str(almuerzo_id)


async def _nombre_insumo(conn, local_id: str, insumo_id: int) -> str:
    cursor = await conn.execute("SELECT nombre FROM insumos WHERE local_id = %s AND id = %s", (local_id, insumo_id))
    fila = await cursor.fetchone()
    return fila["nombre"] if fila else str(insumo_id)


async def reservar(conn, local_id: str, cantidades: dict[int, int], origen: dict[str, int]):
    """Descuenta porciones e insumos para {almuerzo_id: cantidad}.

    Devuelve (costo_por_porcion, alertas_stock_bajo). Lanza 409 si no alcanza algo.
    Debe ejecutarse dentro de una transacción: si falla, todo se revierte.
    """
    (col_origen, id_origen), = origen.items()
    if col_origen not in ORIGENES:
        raise ValueError("Origen de consumo no permitido")
    ids = sorted(cantidades)

    cursor = await conn.execute(
        """
        SELECT r.almuerzo_id, r.insumo_id, r.cantidad, i.costo_unitario
        FROM receta r
        JOIN insumos i ON i.local_id = r.local_id AND i.id = r.insumo_id
        WHERE r.local_id = %s AND r.almuerzo_id = ANY(%s)
        """,
        (local_id, ids),
    )
    recetas = await cursor.fetchall()

    # 1) Porciones del menú: UPDATE condicionado (sin sobreventa).
    for almuerzo_id in ids:
        cursor = await conn.execute(
            """
            UPDATE almuerzos SET porciones_disponibles = porciones_disponibles - %s
            WHERE local_id = %s AND id = %s AND porciones_disponibles >= %s
            RETURNING id
            """,
            (cantidades[almuerzo_id], local_id, almuerzo_id, cantidades[almuerzo_id]),
        )
        if await cursor.fetchone() is None:
            nombre = await _nombre_almuerzo(conn, local_id, almuerzo_id)
            raise HTTPException(status.HTTP_409_CONFLICT, f"Sin porciones disponibles de «{nombre}»")

    # 2) Insumos según receta: consumo total y costo unitario congelado.
    consumo: dict[int, Decimal] = defaultdict(Decimal)
    costo_insumo: dict[int, Decimal] = {}
    costo_por_porcion: dict[int, Decimal] = defaultdict(Decimal)
    for r in recetas:
        consumo[r["insumo_id"]] += Decimal(r["cantidad"]) * cantidades[r["almuerzo_id"]]
        costo_insumo[r["insumo_id"]] = r["costo_unitario"]
        costo_por_porcion[r["almuerzo_id"]] += Decimal(r["cantidad"]) * r["costo_unitario"]

    alertas = []
    for insumo_id in sorted(consumo):
        cantidad = consumo[insumo_id]
        cursor = await conn.execute(
            """
            UPDATE insumos SET stock = stock - %s
            WHERE local_id = %s AND id = %s AND stock >= %s
            RETURNING nombre, stock, stock_minimo
            """,
            (cantidad, local_id, insumo_id, cantidad),
        )
        fila = await cursor.fetchone()
        if fila is None:
            nombre = await _nombre_insumo(conn, local_id, insumo_id)
            raise HTTPException(status.HTTP_409_CONFLICT, f"Stock insuficiente de «{nombre}»")
        if fila["stock"] <= fila["stock_minimo"]:
            alertas.append({"insumo_id": insumo_id, "nombre": fila["nombre"],
                            "stock": str(fila["stock"]), "stock_minimo": str(fila["stock_minimo"])})
        await conn.execute(
            f"""
            INSERT INTO consumos (local_id, {col_origen}, insumo_id, cantidad, costo_unitario)
            VALUES (%s, %s, %s, %s, %s)
            """,
            (local_id, id_origen, insumo_id, cantidad, costo_insumo[insumo_id]),
        )
    return dict(costo_por_porcion), alertas


async def devolver_encargo(conn, local_id: str, encargo_id: int, cantidades: dict[int, int]):
    """Devuelve al stock lo reservado por un encargo cancelado."""
    for almuerzo_id in sorted(cantidades):
        await conn.execute(
            "UPDATE almuerzos SET porciones_disponibles = porciones_disponibles + %s WHERE local_id = %s AND id = %s",
            (cantidades[almuerzo_id], local_id, almuerzo_id),
        )
    cursor = await conn.execute(
        """
        SELECT insumo_id, SUM(cantidad) AS total FROM consumos
        WHERE local_id = %s AND encargo_id = %s GROUP BY insumo_id ORDER BY insumo_id
        """,
        (local_id, encargo_id),
    )
    for fila in await cursor.fetchall():
        await conn.execute(
            "UPDATE insumos SET stock = stock + %s WHERE local_id = %s AND id = %s",
            (fila["total"], local_id, fila["insumo_id"]),
        )
