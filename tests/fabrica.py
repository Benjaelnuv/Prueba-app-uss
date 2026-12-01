"""Constructores de datos para las pruebas de la Fase 2 (vía API, salvo que se indique)."""
import uuid as _uuid

from tests.ayudas import auth, sql


def nuevo_uuid() -> str:
    return str(_uuid.uuid4())


def crear_insumo(client, token, nombre, stock, costo, minimo=0) -> int:
    r = client.post("/api/insumos", headers=auth(token), json={
        "nombre": nombre, "stock": stock, "costo_unitario": costo, "stock_minimo": minimo})
    assert r.status_code == 201, r.text
    return r.json()["id"]


def crear_almuerzo(client, token, nombre, precio, porciones) -> int:
    r = client.post("/api/almuerzos", headers=auth(token), json={
        "nombre": nombre, "precio": precio, "porciones_disponibles": porciones})
    assert r.status_code == 201, r.text
    return r.json()["id"]


def fijar_receta(client, token, almuerzo_id, ingredientes: list[tuple[int, float]]):
    r = client.put(f"/api/almuerzos/{almuerzo_id}/receta", headers=auth(token), json={
        "ingredientes": [{"insumo_id": i, "cantidad": c} for i, c in ingredientes]})
    assert r.status_code == 200, r.text


def vender(client, token, almuerzo_id, cantidad=1, medio="efectivo", uuid=None, cliente=""):
    return client.post("/api/ventas", headers=auth(token), json={
        "client_uuid": uuid or nuevo_uuid(), "medio_pago": medio, "cliente_nombre": cliente,
        "items": [{"almuerzo_id": almuerzo_id, "cantidad": cantidad}]})


def venta_historica(local_id, creado_en_iso, total, medio, estado, vendedor_id, items, cliente=""):
    """Inserta una venta con fecha pasada (solo para pruebas de métricas).
    items: [(almuerzo_id, cantidad, precio_unitario, costo_unitario)]."""
    venta = sql(
        """INSERT INTO ventas (local_id, client_uuid, vendedor_id, medio_pago, estado_pago,
                               cliente_nombre, total, creado_en)
           VALUES (%s, gen_random_uuid(), %s, %s, %s, %s, %s, %s::timestamptz) RETURNING id""",
        (local_id, vendedor_id, medio, estado, cliente, total, creado_en_iso))[0]["id"]
    for almuerzo_id, cantidad, precio, costo in items:
        sql("""INSERT INTO venta_items (local_id, venta_id, almuerzo_id, cantidad, precio_unitario, costo_unitario)
               VALUES (%s, %s, %s, %s, %s, %s)""", (local_id, venta, almuerzo_id, cantidad, precio, costo))
    return venta
