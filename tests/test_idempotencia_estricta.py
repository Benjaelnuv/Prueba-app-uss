"""Idempotencia estricta: mismo UUID + mismo contenido => original; mismo UUID + contenido distinto => 409."""
from tests.ayudas import auth, sql
from tests.fabrica import crear_almuerzo, crear_insumo, fijar_receta, nuevo_uuid, vender


def test_venta_mismo_uuid_mismo_contenido_devuelve_original(client, escenario):
    t = escenario["tokens"]
    almuerzo = crear_almuerzo(client, t["a_dueno"], "Estofado", 4000, 10)
    uid = nuevo_uuid()
    primera = vender(client, t["a_vendedor"], almuerzo, cantidad=2, uuid=uid, cliente="Ana")
    reintento = vender(client, t["a_vendedor"], almuerzo, cantidad=2, uuid=uid, cliente="Ana")
    assert primera.status_code == 201
    assert reintento.status_code == 200
    assert reintento.json()["id"] == primera.json()["id"]
    assert reintento.json()["duplicada"] is True


def test_venta_mismo_uuid_contenido_distinto_da_409_y_no_toca_stock(client, escenario):
    t = escenario["tokens"]
    almuerzo = crear_almuerzo(client, t["a_dueno"], "Charquicán", 4000, 10)
    uid = nuevo_uuid()
    assert vender(client, t["a_vendedor"], almuerzo, cantidad=2, uuid=uid).status_code == 201

    distinto = vender(client, t["a_vendedor"], almuerzo, cantidad=5, uuid=uid)
    assert distinto.status_code == 409
    assert "contenido distinto" in distinto.json()["detail"]
    # El 409 no descontó porciones ni creó ítems
    porciones = sql("SELECT porciones_disponibles FROM almuerzos WHERE id = %s", (almuerzo,))[0]["porciones_disponibles"]
    assert porciones == 8


def test_cambiar_solo_el_medio_de_pago_cuenta_como_contenido_distinto(client, escenario):
    t = escenario["tokens"]
    almuerzo = crear_almuerzo(client, t["a_dueno"], "Pastel de choclo", 4000, 10)
    uid = nuevo_uuid()
    assert vender(client, t["a_vendedor"], almuerzo, uuid=uid, medio="efectivo").status_code == 201
    assert vender(client, t["a_vendedor"], almuerzo, uuid=uid, medio="tarjeta").status_code == 409


def test_montos_equivalentes_tienen_la_misma_huella(client, escenario):
    """2000 y 2000.00 son el mismo pago: el reintento devuelve el original, no 409."""
    t = escenario["tokens"]
    almuerzo = crear_almuerzo(client, t["a_dueno"], "Pollo", 4000, 10)
    v = vender(client, t["a_vendedor"], almuerzo, medio="fiado", cliente="Pedro")
    assert v.status_code == 201
    uid = nuevo_uuid()
    body = {"client_uuid": uid, "medio_pago": "efectivo", "monto": 2000}
    r1 = client.post(f"/api/fiados/{v.json()['id']}/pagos", headers=auth(t["a_vendedor"]), json=body)
    body["monto"] = "2000.00"
    r2 = client.post(f"/api/fiados/{v.json()['id']}/pagos", headers=auth(t["a_vendedor"]), json=body)
    assert r1.status_code == 201
    assert r2.status_code == 200 and r2.json()["duplicado"] is True


def test_encargo_mismo_uuid_contenido_distinto_da_409(client, escenario):
    t = escenario["tokens"]
    almuerzo = crear_almuerzo(client, t["a_dueno"], "Cordero", 6000, 10)
    uid = nuevo_uuid()
    cuerpo = {"client_uuid": uid, "cliente_nombre": "Familia Soto", "hora_retiro": "2030-01-01T13:00:00-03:00",
              "modalidad": "llevar", "items": [{"almuerzo_id": almuerzo, "cantidad": 1}]}
    assert client.post("/api/encargos", headers=auth(t["a_vendedor"]), json=cuerpo).status_code == 201
    assert client.post("/api/encargos", headers=auth(t["a_vendedor"]), json=cuerpo).status_code == 200
    cuerpo["modalidad"] = "servir"
    assert client.post("/api/encargos", headers=auth(t["a_vendedor"]), json=cuerpo).status_code == 409


def test_movimiento_mismo_uuid_contenido_distinto_da_409(client, escenario):
    t = escenario["tokens"]
    insumo = crear_insumo(client, t["a_dueno"], "Harina", 20, 500)
    uid = nuevo_uuid()
    cuerpo = {"client_uuid": uid, "insumo_id": insumo, "tipo": "merma", "cantidad": 1, "nota": "saco roto"}
    assert client.post("/api/movimientos", headers=auth(t["a_vendedor"]), json=cuerpo).status_code == 201
    assert client.post("/api/movimientos", headers=auth(t["a_vendedor"]), json=cuerpo).status_code == 200
    cuerpo["cantidad"] = 2
    assert client.post("/api/movimientos", headers=auth(t["a_vendedor"]), json=cuerpo).status_code == 409
    stock = sql("SELECT stock FROM insumos WHERE id = %s", (insumo,))[0]["stock"]
    assert float(stock) == 19.0  # solo se aplicó el primer movimiento


def test_pago_de_fiado_mismo_uuid_contenido_distinto_da_409(client, escenario):
    t = escenario["tokens"]
    almuerzo = crear_almuerzo(client, t["a_dueno"], "Pago fiado", 5000, 10)
    fiado = vender(client, t["a_vendedor"], almuerzo, medio="fiado").json()
    uid = nuevo_uuid()
    url = f"/api/fiados/{fiado['id']}/pagos"
    assert client.post(url, headers=auth(t["a_vendedor"]), json={"client_uuid": uid, "monto": 1000, "medio_pago": "efectivo"}).status_code == 201
    assert client.post(url, headers=auth(t["a_vendedor"]), json={"client_uuid": uid, "monto": 1000, "medio_pago": "efectivo"}).status_code == 200
    assert client.post(url, headers=auth(t["a_vendedor"]), json={"client_uuid": uid, "monto": 2000, "medio_pago": "efectivo"}).status_code == 409
    # Solo se aplicó el primer pago: saldo 4000
    assert float(client.get("/api/fiados", headers=auth(t["a_vendedor"])).json()[0]["saldo"]) == 4000
