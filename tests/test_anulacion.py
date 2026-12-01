"""Anulación de ventas: reversa exacta, idempotente, segura frente a concurrencia, y reglas de negocio."""
import threading
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import httpx

from tests.ayudas import auth, sql
from tests.fabrica import crear_almuerzo, crear_insumo, fijar_receta, nuevo_uuid, venta_historica, vender

SANTIAGO = ZoneInfo("America/Santiago")
MOTIVO = "Se marcó un plato de más por error"


def _stock(insumo):
    return float(sql("SELECT stock FROM insumos WHERE id = %s", (insumo,))[0]["stock"])


def _porciones(almuerzo):
    return sql("SELECT porciones_disponibles FROM almuerzos WHERE id = %s", (almuerzo,))[0]["porciones_disponibles"]


def _anular(client, token, venta_id, motivo=MOTIVO):
    return client.post(f"/api/ventas/{venta_id}/anular", headers=auth(token), json={"motivo": motivo})


def _preparar(client, t, porciones=10, stock=20):
    arroz = crear_insumo(client, t["a_dueno"], f"Arroz anul {nuevo_uuid()[:4]}", stock, 100)
    plato = crear_almuerzo(client, t["a_dueno"], f"Plato anul {nuevo_uuid()[:4]}", 4000, porciones)
    fijar_receta(client, t["a_dueno"], plato, [(arroz, 2)])
    return arroz, plato


# ------------------------------------------------------------- reversa exacta

def test_anular_restaura_porciones_e_insumos_y_no_borra_la_venta(client, escenario):
    t = escenario["tokens"]
    arroz, plato = _preparar(client, t)
    v = vender(client, t["a_vendedor"], plato, cantidad=3).json()
    assert _porciones(plato) == 7 and _stock(arroz) == 14

    r = _anular(client, t["a_dueno"], v["id"])
    assert r.status_code == 200, r.text
    assert r.json()["duplicada"] is False and r.json()["restaurado"] == {"porciones": True, "insumos": 1}
    assert _porciones(plato) == 10 and _stock(arroz) == 20
    fila = sql("SELECT anulada, motivo_anulacion, anulada_por IS NOT NULL AS quien FROM ventas WHERE id = %s", (v["id"],))[0]
    assert fila["anulada"] is True and fila["motivo_anulacion"] == MOTIVO and fila["quien"] is True


def test_segunda_anulacion_es_idempotente_y_no_reversa_dos_veces(client, escenario):
    t = escenario["tokens"]
    arroz, plato = _preparar(client, t)
    v = vender(client, t["a_vendedor"], plato, cantidad=2).json()
    primera = _anular(client, t["a_dueno"], v["id"])
    segunda = _anular(client, t["a_dueno"], v["id"], motivo="otro motivo distinto")
    assert primera.json()["duplicada"] is False
    assert segunda.status_code == 200 and segunda.json()["duplicada"] is True
    assert segunda.json()["motivo"] == MOTIVO, "el motivo original se conserva"
    assert _porciones(plato) == 10 and _stock(arroz) == 20, "no se restauró dos veces"


def test_motivo_obligatorio_y_solo_para_dueno(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    v = vender(client, t["a_vendedor"], plato).json()
    assert _anular(client, t["a_vendedor"], v["id"]).status_code == 403
    assert client.post(f"/api/ventas/{v['id']}/anular", headers=auth(t["a_dueno"]), json={}).status_code == 422
    assert _anular(client, t["a_dueno"], v["id"], motivo="ab").status_code == 422
    assert _anular(client, t["a_dueno"], 999999).status_code == 404


def test_venta_de_otro_local_no_se_puede_anular(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    v = vender(client, t["a_vendedor"], plato).json()
    assert _anular(client, t["b_dueno"], v["id"]).status_code == 404


# ------------------------------------------------------------- reglas de negocio

def test_fiado_sin_abonos_se_anula_y_sale_de_la_cartera(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    f = vender(client, t["a_vendedor"], plato, medio="fiado", cliente="Deudor").json()
    antes = client.get("/api/metricas?periodo=dia", headers=auth(t["a_dueno"])).json()["metricas"]
    assert float(antes["cartera_pendiente"]) == 4000
    assert _anular(client, t["a_dueno"], f["id"]).status_code == 200
    despues = client.get("/api/metricas?periodo=dia", headers=auth(t["a_dueno"])).json()["metricas"]
    assert float(despues["cartera_pendiente"]) == 0 and float(despues["fiado_generado"]) == 0
    assert client.get("/api/fiados", headers=auth(t["a_vendedor"])).json() == []


def test_fiado_con_abono_no_se_anula_y_no_admite_mas_abonos(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    f = vender(client, t["a_vendedor"], plato, medio="fiado").json()
    client.post(f"/api/fiados/{f['id']}/pagos", headers=auth(t["a_vendedor"]),
                json={"client_uuid": nuevo_uuid(), "monto": 1000, "medio_pago": "efectivo"})
    r = _anular(client, t["a_dueno"], f["id"])
    assert r.status_code == 409 and "abono" in r.json()["detail"]
    assert sql("SELECT anulada FROM ventas WHERE id = %s", (f["id"],))[0]["anulada"] is False


def test_abono_a_venta_ya_anulada_se_rechaza(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    f = vender(client, t["a_vendedor"], plato, medio="fiado").json()
    _anular(client, t["a_dueno"], f["id"])
    r = client.post(f"/api/fiados/{f['id']}/pagos", headers=auth(t["a_vendedor"]),
                    json={"client_uuid": nuevo_uuid(), "monto": 500, "medio_pago": "efectivo"})
    assert r.status_code == 409


def test_venta_de_dia_anterior_restaura_insumos_pero_no_porciones_de_hoy(client, escenario):
    t = escenario["tokens"]
    arroz = crear_insumo(client, t["a_dueno"], "Arroz historico", 5, 100)
    plato = crear_almuerzo(client, t["a_dueno"], "Plato historico", 4000, 6)
    ayer = (datetime.now(SANTIAGO) - timedelta(days=1)).replace(hour=13, minute=0)
    venta_id = venta_historica(escenario["local_a"], ayer.isoformat(), 4000, "efectivo", "pagado",
                               escenario["usuarios"]["a_vendedor"], [(plato, 1, 4000, 100)])
    sql("""INSERT INTO consumos (local_id, venta_id, insumo_id, cantidad, costo_unitario, creado_en)
           VALUES (%s, %s, %s, 2, 100, %s)""", (escenario["local_a"], venta_id, arroz, ayer.isoformat()))
    assert _stock(arroz) == 5 and _porciones(plato) == 6

    r = _anular(client, t["a_dueno"], venta_id)
    assert r.status_code == 200 and r.json()["restaurado"]["porciones"] is False
    assert _stock(arroz) == 7, "los insumos sí vuelven al stock"
    assert _porciones(plato) == 6, "los cupos de hoy no se inflan por una venta de ayer"


def test_caja_cerrada_bloquea_la_anulacion(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    v = vender(client, t["a_vendedor"], plato).json()
    assert client.post("/api/cierres", headers=auth(t["a_dueno"]), json={}).status_code == 201
    r = _anular(client, t["a_dueno"], v["id"])
    assert r.status_code == 409 and "caja" in r.json()["detail"]


def test_venta_de_encargo_no_se_anula_desde_aqui(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    enc = client.post("/api/encargos", headers=auth(t["a_vendedor"]), json={
        "client_uuid": nuevo_uuid(), "cliente_nombre": "Encargo Anul", "hora_retiro": "2030-01-01T13:00:00-03:00",
        "modalidad": "llevar", "items": [{"almuerzo_id": plato, "cantidad": 1}]}).json()
    entrega = client.post(f"/api/encargos/{enc['id']}/entregar", headers=auth(t["a_vendedor"]),
                          json={"medio_pago": "efectivo"}).json()
    assert _anular(client, t["a_dueno"], entrega["venta_id"]).status_code == 409


# ------------------------------------------------------------- efectos en reportes

def test_metricas_y_csv_excluyen_las_ventas_anuladas(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    buena = vender(client, t["a_vendedor"], plato, cliente="Cliente Bueno").json()
    mala = vender(client, t["a_vendedor"], plato, cliente="Cliente Erroneo").json()
    _anular(client, t["a_dueno"], mala["id"])
    hoy = datetime.now(SANTIAGO).date().isoformat()
    m = client.get("/api/metricas?periodo=dia", headers=auth(t["a_dueno"])).json()["metricas"]
    assert m["n_ventas"] == 1 and float(m["ingresos"]) == 4000
    csv = client.get(f"/api/exportes/ventas.csv?desde={hoy}&hasta={hoy}", headers=auth(t["a_dueno"])).content.decode("utf-8-sig")
    assert "Cliente Bueno" in csv and "Cliente Erroneo" not in csv
    assert buena["id"] != mala["id"]


def test_listado_del_dueno_muestra_la_anulacion(client, escenario):
    t = escenario["tokens"]
    _, plato = _preparar(client, t)
    v = vender(client, t["a_vendedor"], plato).json()
    _anular(client, t["a_dueno"], v["id"])
    fila = next(x for x in client.get("/api/ventas", headers=auth(t["a_dueno"])).json() if x["id"] == v["id"])
    assert fila["anulada"] is True and fila["motivo_anulacion"] == MOTIVO


# ------------------------------------------------------------- concurrencia real

def test_anulaciones_simultaneas_restauran_el_stock_una_sola_vez(servidor_real, escenario):
    base, t = servidor_real, escenario["tokens"]
    with httpx.Client(base_url=base, timeout=15) as api:
        arroz, plato = _preparar(api, t, porciones=10, stock=20)
        v = vender(api, t["a_vendedor"], plato, cantidad=3).json()
    assert _porciones(plato) == 7 and _stock(arroz) == 14

    barrera = threading.Barrier(4)

    def anular(_):
        with httpx.Client(base_url=base, timeout=15) as c:
            barrera.wait()
            r = c.post(f"/api/ventas/{v['id']}/anular", headers=auth(t["a_dueno"]), json={"motivo": MOTIVO})
            return r.status_code, r.json()["duplicada"]

    with ThreadPoolExecutor(max_workers=4) as pool:
        resultados = list(pool.map(anular, range(4)))
    assert all(code == 200 for code, _ in resultados)
    assert sorted(d for _, d in resultados) == [False, True, True, True]
    assert _porciones(plato) == 10 and _stock(arroz) == 20, "exactamente una reversa"
