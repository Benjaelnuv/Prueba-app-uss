from tests.ayudas import auth
from tests.fabrica import crear_almuerzo, nuevo_uuid, vender


def test_ciclo_de_fiado_con_pagos_parciales(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Fiado plato", 6000, 10)
    venta = vender(client, t["a_vendedor"], plato, medio="fiado", cliente="Sra. Rojas").json()

    pendientes = client.get("/api/fiados", headers=auth(t["a_vendedor"])).json()
    assert float(pendientes[0]["saldo"]) == 6000

    pago = client.post(f"/api/fiados/{venta['id']}/pagos", headers=auth(t["a_vendedor"]),
                       json={"client_uuid": nuevo_uuid(), "monto": 2000, "medio_pago": "efectivo"})
    assert pago.status_code == 201 and float(pago.json()["saldo_restante"]) == 4000

    excedido = client.post(f"/api/fiados/{venta['id']}/pagos", headers=auth(t["a_vendedor"]),
                           json={"client_uuid": nuevo_uuid(), "monto": 5000, "medio_pago": "tarjeta"})
    assert excedido.status_code == 422  # no sobrepagar

    total = client.post(f"/api/fiados/{venta['id']}/pagos", headers=auth(t["a_vendedor"]),
                        json={"client_uuid": nuevo_uuid(), "monto": 4000, "medio_pago": "transferencia"})
    assert total.status_code == 201 and float(total.json()["saldo_restante"]) == 0
    assert client.get("/api/fiados", headers=auth(t["a_vendedor"])).json() == []
    assert client.post(f"/api/fiados/{venta['id']}/pagos", headers=auth(t["a_vendedor"]),
                       json={"client_uuid": nuevo_uuid(), "monto": 1, "medio_pago": "efectivo"}).status_code == 409


def test_no_se_paga_una_venta_que_no_es_fiado(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Pagado al contado", 3000, 10)
    venta = vender(client, t["a_vendedor"], plato, medio="efectivo").json()
    r = client.post(f"/api/fiados/{venta['id']}/pagos", headers=auth(t["a_vendedor"]),
                    json={"client_uuid": nuevo_uuid(), "monto": 100, "medio_pago": "efectivo"})
    assert r.status_code == 422


def test_fiado_de_otro_local_no_es_visible(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Privado A", 3000, 10)
    venta = vender(client, t["a_vendedor"], plato, medio="fiado").json()
    r = client.post(f"/api/fiados/{venta['id']}/pagos", headers=auth(t["b_vendedor"]),
                    json={"client_uuid": nuevo_uuid(), "monto": 100, "medio_pago": "efectivo"})
    assert r.status_code == 404
    assert client.get("/api/fiados", headers=auth(t["b_vendedor"])).json() == []
