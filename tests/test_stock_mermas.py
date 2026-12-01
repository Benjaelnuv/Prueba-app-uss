from tests.ayudas import auth, sql
from tests.fabrica import crear_insumo, nuevo_uuid


def _mov(client, token, insumo, tipo, cantidad, nota=""):
    return client.post("/api/movimientos", headers=auth(token), json={
        "client_uuid": nuevo_uuid(), "insumo_id": insumo, "tipo": tipo, "cantidad": cantidad, "nota": nota})


def test_merma_descuenta_stock_y_registra_costo(client, escenario):
    t = escenario["tokens"]
    tomate = crear_insumo(client, t["a_dueno"], "Tomate", 10, 400, minimo=3)
    r = _mov(client, t["a_vendedor"], tomate, "merma", 2, "tomates podridos")
    assert r.status_code == 201
    fila = sql("SELECT costo_total, tipo FROM movimientos WHERE id = %s", (r.json()["movimiento_id"],))[0]
    assert float(fila["costo_total"]) == 800 and fila["tipo"] == "merma"
    assert float(sql("SELECT stock FROM insumos WHERE id = %s", (tomate,))[0]["stock"]) == 8


def test_salida_nunca_deja_stock_negativo(client, escenario):
    t = escenario["tokens"]
    aceite = crear_insumo(client, t["a_dueno"], "Aceite", 1, 1500)
    assert _mov(client, t["a_vendedor"], aceite, "salida", 2).status_code == 409
    assert float(sql("SELECT stock FROM insumos WHERE id = %s", (aceite,))[0]["stock"]) == 1


def test_vendedor_no_registra_entradas(client, escenario):
    t = escenario["tokens"]
    sal = crear_insumo(client, t["a_dueno"], "Sal", 1, 100)
    assert _mov(client, t["a_vendedor"], sal, "entrada", 5).status_code == 403
    assert _mov(client, t["a_dueno"], sal, "entrada", 5).status_code == 201


def test_alertas_de_stock_bajo_y_evento_en_tiempo_real(client, escenario):
    t = escenario["tokens"]
    harina = crear_insumo(client, t["a_dueno"], "Harina alerta", 10, 500, minimo=4)
    crear_insumo(client, t["a_dueno"], "Sobrada", 50, 100, minimo=4)
    assert client.get("/api/alertas/stock-bajo", headers=auth(t["a_vendedor"])).json() == []
    _mov(client, t["a_vendedor"], harina, "merma", 7)
    alertas = client.get("/api/alertas/stock-bajo", headers=auth(t["a_vendedor"])).json()
    assert [a["nombre"] for a in alertas] == ["Harina alerta"]


def test_ajuste_de_precio_de_insumo_solo_del_dueno(client, escenario):
    t = escenario["tokens"]
    sal = crear_insumo(client, t["a_dueno"], "Sal precio", 1, 100)
    assert client.patch(f"/api/insumos/{sal}", headers=auth(t["a_vendedor"]), json={"costo_unitario": 1}).status_code == 403
    assert client.patch(f"/api/insumos/{sal}", headers=auth(t["a_dueno"]), json={"costo_unitario": 150}).status_code == 200
