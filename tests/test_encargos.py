from tests.ayudas import auth, sql
from tests.fabrica import crear_almuerzo, crear_insumo, fijar_receta, nuevo_uuid


def _encargo(almuerzo_id, cantidad=3, uuid=None, hora="2030-01-01T13:00:00-03:00"):
    return {"client_uuid": uuid or nuevo_uuid(), "cliente_nombre": "Don Hernán", "hora_retiro": hora,
            "modalidad": "llevar", "items": [{"almuerzo_id": almuerzo_id, "cantidad": cantidad}]}


def _preparar(client, t):
    arroz = crear_insumo(client, t["a_dueno"], "Arroz enc", 20, 100)
    plato = crear_almuerzo(client, t["a_dueno"], "Arroz a la cubana", 4000, 5)
    fijar_receta(client, t["a_dueno"], plato, [(arroz, 1)])
    return arroz, plato


def test_encargo_reserva_porciones_e_insumos_y_al_cancelar_los_devuelve(client, escenario):
    t = escenario["tokens"]
    arroz, plato = _preparar(client, t)
    r = client.post("/api/encargos", headers=auth(t["a_vendedor"]), json=_encargo(plato, 3))
    assert r.status_code == 201
    assert sql("SELECT porciones_disponibles FROM almuerzos WHERE id = %s", (plato,))[0]["porciones_disponibles"] == 2
    assert float(sql("SELECT stock FROM insumos WHERE id = %s", (arroz,))[0]["stock"]) == 17

    cancelado = client.post(f"/api/encargos/{r.json()['id']}/cancelar", headers=auth(t["a_vendedor"]))
    assert cancelado.status_code == 200
    assert sql("SELECT porciones_disponibles FROM almuerzos WHERE id = %s", (plato,))[0]["porciones_disponibles"] == 5
    assert float(sql("SELECT stock FROM insumos WHERE id = %s", (arroz,))[0]["stock"]) == 20
    # Repetir la misma cancelación no devuelve stock dos veces
    repetido = client.post(f"/api/encargos/{r.json()['id']}/cancelar", headers=auth(t["a_vendedor"]))
    assert repetido.status_code == 200 and repetido.json()["duplicada"] is True
    assert sql("SELECT porciones_disponibles FROM almuerzos WHERE id = %s", (plato,))[0]["porciones_disponibles"] == 5
    assert float(sql("SELECT stock FROM insumos WHERE id = %s", (arroz,))[0]["stock"]) == 20


def test_encargo_sin_cupo_da_409(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    assert client.post("/api/encargos", headers=auth(t["a_vendedor"]), json=_encargo(plato, 6)).status_code == 409


def test_entregar_encargo_crea_venta_con_costos_congelados(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    enc = client.post("/api/encargos", headers=auth(t["a_vendedor"]), json=_encargo(plato, 2)).json()

    entrega = client.post(f"/api/encargos/{enc['id']}/entregar", headers=auth(t["a_vendedor"]),
                          json={"medio_pago": "transferencia"})
    assert entrega.status_code == 200
    assert float(entrega.json()["total"]) == 8000

    item = sql("SELECT precio_unitario, costo_unitario FROM venta_items WHERE venta_id = %s", (entrega.json()["venta_id"],))[0]
    assert float(item["precio_unitario"]) == 4000 and float(item["costo_unitario"]) == 100

    # Reentregar responde la venta original (sin segundo cobro); cancelar uno entregado es 409
    otra = client.post(f"/api/encargos/{enc['id']}/entregar", headers=auth(t["a_vendedor"]),
                       json={"medio_pago": "efectivo"})
    assert otra.status_code == 200 and otra.json()["duplicada"] is True
    assert otra.json()["venta_id"] == entrega.json()["venta_id"]
    assert otra.json()["medio_pago"] == "transferencia"
    assert sql("SELECT count(*) AS n FROM ventas WHERE cliente_nombre = 'Don Hernán'")[0]["n"] == 1
    assert client.post(f"/api/encargos/{enc['id']}/cancelar", headers=auth(t["a_vendedor"])).status_code == 409
    assert sql("SELECT porciones_disponibles FROM almuerzos WHERE id = %s", (plato,))[0]["porciones_disponibles"] == 3


def test_hora_de_retiro_sin_zona_horaria_se_rechaza(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    r = client.post("/api/encargos", headers=auth(t["a_vendedor"]), json=_encargo(plato, 1, hora="2030-01-01T13:00:00"))
    assert r.status_code == 422


def test_listado_por_estado(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    client.post("/api/encargos", headers=auth(t["a_vendedor"]), json=_encargo(plato, 1))
    pendientes = client.get("/api/encargos?estado=pendiente", headers=auth(t["a_vendedor"])).json()
    assert len(pendientes) == 1 and pendientes[0]["estado"] == "pendiente"
    assert client.get("/api/encargos?estado=otro", headers=auth(t["a_vendedor"])).status_code == 422
