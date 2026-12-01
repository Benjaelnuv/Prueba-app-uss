import uuid

import jwt
import psycopg
import pytest

from app.seguridad import crear_token
from tests.ayudas import SECRETO, auth, sql, token_forjado


def _crear_datos_de_local(client, token_dueno: str, token_vendedor: str, nombre: str) -> dict:
    h = auth(token_dueno)
    client.post("/api/insumos", headers=h, json={"nombre": f"Arroz {nombre}", "stock": 5})
    almuerzo = client.post("/api/almuerzos", headers=h, json={"nombre": f"Pollo {nombre}", "precio": 3000, "porciones_disponibles": 10})
    assert almuerzo.status_code == 201
    venta = client.post("/api/ventas", headers=auth(token_vendedor), json={
        "client_uuid": str(uuid.uuid4()),
        "medio_pago": "efectivo", "items": [{"almuerzo_id": almuerzo.json()["id"], "cantidad": 2}]})
    assert venta.status_code == 201
    return {"almuerzo_id": almuerzo.json()["id"], "venta_id": venta.json()["id"]}


def test_un_local_no_ve_datos_de_otro(client, escenario):
    t = escenario["tokens"]
    datos_a = _crear_datos_de_local(client, t["a_dueno"], t["a_vendedor"], "Alfa")
    b = auth(t["b_dueno"])
    assert client.get("/api/insumos", headers=b).json() == []
    assert client.get("/api/almuerzos", headers=b).json() == []
    assert client.get("/api/stock", headers=b).json() == []
    assert client.get("/api/ventas", headers=b).json() == []
    assert [v["id"] for v in client.get("/api/ventas", headers=auth(t["a_dueno"])).json()] == [datos_a["venta_id"]]


def test_local_id_en_body_se_rechaza_y_no_crea_venta(client, escenario):
    t = escenario["tokens"]
    datos_a = _crear_datos_de_local(client, t["a_dueno"], t["a_vendedor"], "Beta")
    intento = client.post("/api/ventas", headers=auth(t["b_vendedor"]), json={
        "client_uuid": "44444444-4444-4444-4444-444444444444", "medio_pago": "efectivo",
        "local_id": escenario["local_a"],  # intento de suplantación
        "items": [{"almuerzo_id": datos_a["almuerzo_id"], "cantidad": 1}]})
    assert intento.status_code == 422
    assert sql("SELECT count(*) AS n FROM ventas WHERE local_id = %s", (escenario["local_a"],))[0]["n"] == 1


def test_local_id_en_query_params_se_ignora(client, escenario):
    t = escenario["tokens"]
    _crear_datos_de_local(client, t["a_dueno"], t["a_vendedor"], "Gamma")
    respuesta = client.get(f"/api/ventas?local_id={escenario['local_a']}", headers=auth(t["b_dueno"]))
    assert respuesta.status_code == 200
    assert respuesta.json() == []


def test_no_se_puede_vender_con_almuerzo_de_otro_local(client, escenario):
    t = escenario["tokens"]
    datos_a = _crear_datos_de_local(client, t["a_dueno"], t["a_vendedor"], "Delta")
    intento = client.post("/api/ventas", headers=auth(t["b_vendedor"]), json={
        "client_uuid": "55555555-5555-5555-5555-555555555555", "medio_pago": "efectivo",
        "items": [{"almuerzo_id": datos_a["almuerzo_id"], "cantidad": 1}]})
    assert intento.status_code == 422


def test_token_con_local_ajeno_se_rechaza(client, escenario):
    forjado = token_forjado(escenario["usuarios"]["a_dueno"], escenario["local_b"], "dueno")
    assert client.get("/api/almuerzos", headers=auth(forjado)).status_code == 401


def test_base_de_datos_impide_referencias_cruzadas(escenario):
    a, b = escenario["local_a"], escenario["local_b"]
    almuerzo_a = sql("INSERT INTO almuerzos (local_id, nombre, precio) VALUES (%s, 'Sopa A', 1000) RETURNING id", (a,))[0]["id"]
    venta_b = sql("""INSERT INTO ventas (local_id, client_uuid, vendedor_id, medio_pago, estado_pago, total)
                     VALUES (%s, gen_random_uuid(), %s, 'efectivo', 'pagado', 0) RETURNING id""",
                  (b, escenario["usuarios"]["b_vendedor"]))[0]["id"]
    with pytest.raises(psycopg.errors.ForeignKeyViolation):
        sql("INSERT INTO venta_items (local_id, venta_id, almuerzo_id, cantidad, precio_unitario) VALUES (%s, %s, %s, 1, 1)",
            (b, venta_b, almuerzo_a))
