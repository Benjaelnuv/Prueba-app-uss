from tests.ayudas import auth, sql

UUID_VENTA = "77777777-7777-7777-7777-777777777777"


def _preparar(client, escenario):
    h = auth(escenario["tokens"]["a_dueno"])
    almuerzo = client.post("/api/almuerzos", headers=h, json={"nombre": "Cazuela", "precio": 4000, "porciones_disponibles": 10})
    return almuerzo.json()["id"]


def _venta(almuerzo_id, uuid=UUID_VENTA, cantidad=2, medio="efectivo"):
    return {"client_uuid": uuid, "medio_pago": medio, "cliente_nombre": "Don Juan",
            "items": [{"almuerzo_id": almuerzo_id, "cantidad": cantidad}]}


def test_reenvio_de_la_misma_venta_no_duplica(client, escenario):
    v = auth(escenario["tokens"]["a_vendedor"])
    almuerzo = _preparar(client, escenario)

    primera = client.post("/api/ventas", headers=v, json=_venta(almuerzo))
    segunda = client.post("/api/ventas", headers=v, json=_venta(almuerzo))
    tercera = client.post("/api/ventas", headers=v, json=_venta(almuerzo))

    assert primera.status_code == 201 and primera.json()["duplicada"] is False
    assert segunda.status_code == 200 and segunda.json()["duplicada"] is True
    assert tercera.json()["id"] == primera.json()["id"]
    assert sql("SELECT count(*) AS n FROM ventas WHERE client_uuid = %s", (UUID_VENTA,))[0]["n"] == 1
    assert sql("SELECT count(*) AS n FROM venta_items WHERE venta_id = %s", (primera.json()["id"],))[0]["n"] == 1


def test_total_se_calcula_en_servidor_y_no_se_duplica(client, escenario):
    v = auth(escenario["tokens"]["a_vendedor"])
    almuerzo = _preparar(client, escenario)
    respuesta = client.post("/api/ventas", headers=v, json=_venta(almuerzo, cantidad=3))
    assert float(respuesta.json()["total"]) == 12000.0
    client.post("/api/ventas", headers=v, json=_venta(almuerzo, cantidad=3))
    assert sql("SELECT COALESCE(SUM(total), 0) AS t FROM ventas WHERE local_id = %s", (escenario["local_a"],))[0]["t"] == 12000


def test_mismo_uuid_en_locales_distintos_son_ventas_distintas(client, escenario):
    almuerzo_a = _preparar(client, escenario)
    b = client.post("/api/almuerzos", headers=auth(escenario["tokens"]["b_dueno"]),
                    json={"nombre": "Cazuela B", "precio": 5000, "porciones_disponibles": 10}).json()["id"]
    ra = client.post("/api/ventas", headers=auth(escenario["tokens"]["a_vendedor"]), json=_venta(almuerzo_a))
    rb = client.post("/api/ventas", headers=auth(escenario["tokens"]["b_vendedor"]), json=_venta(b))
    assert ra.status_code == 201 and rb.status_code == 201
    assert ra.json()["id"] != rb.json()["id"]


def test_venta_fiado_queda_pendiente(client, escenario):
    v = auth(escenario["tokens"]["a_vendedor"])
    almuerzo = _preparar(client, escenario)
    respuesta = client.post("/api/ventas", headers=v, json=_venta(almuerzo, uuid="88888888-8888-8888-8888-888888888888", medio="fiado"))
    assert respuesta.status_code == 201
    estado = sql("SELECT estado_pago FROM ventas WHERE id = %s", (respuesta.json()["id"],))[0]["estado_pago"]
    assert estado == "pendiente"
