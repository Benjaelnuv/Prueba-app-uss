"""Cierre de caja diario y exportación CSV (solo dueño, aislada por local, sin inyección de fórmulas)."""
import csv
import io
from datetime import datetime
from zoneinfo import ZoneInfo

from tests.ayudas import auth, sql
from tests.fabrica import crear_almuerzo, nuevo_uuid, vender

SANTIAGO = ZoneInfo("America/Santiago")


def _hoy():
    return datetime.now(SANTIAGO).date().isoformat()


def test_cierre_de_caja_cuadra_por_medio_de_pago(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Caja", 2000, 50)
    vender(client, t["a_vendedor"], plato, cantidad=2, medio="efectivo")         # 4000 efectivo
    vender(client, t["a_vendedor"], plato, cantidad=1, medio="transferencia")    # 2000 transferencia
    fiado = vender(client, t["a_vendedor"], plato, cantidad=3, medio="fiado").json()  # 6000 fiado
    client.post(f"/api/fiados/{fiado['id']}/pagos", headers=auth(t["a_vendedor"]),
                json={"client_uuid": nuevo_uuid(), "monto": 1000, "medio_pago": "efectivo"})

    r = client.post("/api/cierres", headers=auth(t["a_dueno"]), json={})
    assert r.status_code == 201, r.text
    cierre = r.json()
    assert float(cierre["efectivo"]) == 5000        # 4000 ventas + 1000 cobro de fiado
    assert float(cierre["transferencia"]) == 2000
    assert float(cierre["tarjeta"]) == 0
    assert float(cierre["fiado_pendiente"]) == 5000
    assert cierre["n_ventas"] == 3
    assert client.post("/api/cierres", headers=auth(t["a_dueno"]), json={}).status_code == 409


def test_vendedor_no_cierra_caja_ni_exporta(client, escenario):
    t = escenario["tokens"]
    assert client.post("/api/cierres", headers=auth(t["a_vendedor"]), json={}).status_code == 403
    assert client.get(f"/api/exportes/ventas.csv?desde={_hoy()}&hasta={_hoy()}",
                      headers=auth(t["a_vendedor"])).status_code == 403


def test_exportacion_csv_de_ventas_del_periodo(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "CSV", 2500, 50)
    vender(client, t["a_vendedor"], plato, medio="efectivo", cliente="Juana Pérez")
    r = client.get(f"/api/exportes/ventas.csv?desde={_hoy()}&hasta={_hoy()}", headers=auth(t["a_dueno"]))
    assert r.status_code == 200
    assert r.headers["content-type"].startswith("text/csv")
    assert "attachment" in r.headers["content-disposition"]
    filas = list(csv.DictReader(io.StringIO(r.content.decode("utf-8-sig"))))
    assert len(filas) == 1
    assert filas[0]["cliente_nombre"] == "Juana Pérez" and filas[0]["total"] == "2500.00"


def test_csv_neutraliza_formulas_de_hoja_de_calculo(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Formula", 1000, 5)
    vender(client, t["a_vendedor"], plato, medio="efectivo", cliente='=HYPERLINK("http://x","a")')
    r = client.get(f"/api/exportes/ventas.csv?desde={_hoy()}&hasta={_hoy()}", headers=auth(t["a_dueno"]))
    assert "'=HYPERLINK" in r.content.decode("utf-8-sig")


def test_exportacion_no_mezcla_locales(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Privado", 1000, 5)
    vender(client, t["a_vendedor"], plato, medio="efectivo", cliente="Solo de A")
    r = client.get(f"/api/exportes/ventas.csv?desde={_hoy()}&hasta={_hoy()}", headers=auth(t["b_dueno"]))
    assert "Solo de A" not in r.content.decode("utf-8-sig")


def test_exportacion_valida_rango(client, escenario):
    t = escenario["tokens"]
    assert client.get("/api/exportes/ventas.csv?desde=2025-02-10&hasta=2025-02-01",
                      headers=auth(t["a_dueno"])).status_code == 422
    assert client.get("/api/exportes/ventas.csv?desde=2024-01-01&hasta=2025-06-01",
                      headers=auth(t["a_dueno"])).status_code == 422
