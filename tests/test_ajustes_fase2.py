"""Ajustes previos a la Fase 3: contrato monetario, transiciones idempotentes, cartera y guarda del seed."""
import re
import uuid
from concurrent.futures import ThreadPoolExecutor
import threading

import httpx
import pytest

from scripts.seed_demo import ejecutar, verificar_entorno
from tests.ayudas import URL_TEST, auth, sql
from tests.fabrica import crear_almuerzo, crear_insumo, fijar_receta, nuevo_uuid, vender

DINERO = re.compile(r"^-?\d+\.\d{2}$")   # montos: siempre texto con 2 decimales
CANTIDAD = re.compile(r"^-?\d+\.\d{3}$")


# ------------------------------------------------------------------ 1. contrato monetario

def test_montos_salen_como_texto_decimal_no_float(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Contrato", 2500, 10)
    venta = vender(client, t["a_vendedor"], plato, cantidad=2)
    assert DINERO.match(venta.json()["total"]), venta.json()

    metricas = client.get("/api/metricas?periodo=dia", headers=auth(t["a_dueno"])).json()
    for clave in ("ingresos", "cobrado", "costo_insumos", "ganancia_neta", "cartera_pendiente"):
        assert isinstance(metricas["metricas"][clave], str), clave
        assert DINERO.match(metricas["metricas"][clave]), (clave, metricas["metricas"][clave])
    assert isinstance(metricas["metricas"]["margen_pct"], (float, int, type(None)))  # porcentaje: número


def test_cantidades_de_stock_son_texto_con_tres_decimales(client, escenario):
    t = escenario["tokens"]
    crear_insumo(client, t["a_dueno"], "Harina contrato", 2.5, 1000)
    fila = next(i for i in client.get("/api/stock", headers=auth(t["a_vendedor"])).json() if i["nombre"] == "Harina contrato")
    assert CANTIDAD.match(fila["stock"]), fila["stock"]


def test_csv_y_json_coinciden_en_el_total(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Coherencia", 1990, 10)
    venta = vender(client, t["a_vendedor"], plato).json()
    hoy = venta["creado_en"][:10]
    csv = client.get(f"/api/exportes/ventas.csv?desde={hoy}&hasta={hoy}", headers=auth(t["a_dueno"])).content.decode("utf-8-sig")
    assert "1990.00" in csv and venta["total"] == "1990.00"


# ------------------------------------------------- 2. transiciones de encargo idempotentes

def _encargo(client, t, plato, cantidad=2):
    body = {"client_uuid": nuevo_uuid(), "cliente_nombre": "Cliente Idem", "hora_retiro": "2030-01-01T13:00:00-03:00",
            "modalidad": "llevar", "items": [{"almuerzo_id": plato, "cantidad": cantidad}]}
    r = client.post("/api/encargos", headers=auth(t["a_vendedor"]), json=body)
    assert r.status_code == 201
    return r.json()["id"]


def test_entregar_dos_veces_cobra_una_sola_vez(client, escenario):
    t = escenario["tokens"]
    arroz = crear_insumo(client, t["a_dueno"], "Arroz idem", 10, 100)
    plato = crear_almuerzo(client, t["a_dueno"], "Idem plato", 4000, 5)
    fijar_receta(client, t["a_dueno"], plato, [(arroz, 1)])
    enc = _encargo(client, t, plato)
    h = auth(t["a_vendedor"])

    primera = client.post(f"/api/encargos/{enc}/entregar", headers=h, json={"medio_pago": "efectivo"})
    segunda = client.post(f"/api/encargos/{enc}/entregar", headers=h, json={"medio_pago": "tarjeta"})
    assert primera.status_code == 200 and primera.json()["duplicada"] is False
    assert segunda.status_code == 200 and segunda.json()["duplicada"] is True
    assert segunda.json()["estado"] == "entregado"
    assert segunda.json()["venta_id"] == primera.json()["venta_id"]
    assert segunda.json()["medio_pago"] == "efectivo"            # el cobro original no cambia
    assert sql("SELECT count(*) AS n FROM venta_items WHERE venta_id = %s", (primera.json()["venta_id"],))[0]["n"] == 1
    assert sql("SELECT count(*) AS n FROM ventas WHERE local_id = %s AND total = 8000", (escenario["local_a"],))[0]["n"] == 1


def test_cancelar_dos_veces_devuelve_stock_una_sola_vez(client, escenario):
    t = escenario["tokens"]
    arroz = crear_insumo(client, t["a_dueno"], "Arroz idem2", 10, 100)
    plato = crear_almuerzo(client, t["a_dueno"], "Idem plato2", 4000, 5)
    fijar_receta(client, t["a_dueno"], plato, [(arroz, 1)])
    enc = _encargo(client, t, plato, cantidad=3)
    h = auth(t["a_vendedor"])

    primera = client.post(f"/api/encargos/{enc}/cancelar", headers=h)
    segunda = client.post(f"/api/encargos/{enc}/cancelar", headers=h)
    assert primera.json()["duplicada"] is False
    assert segunda.status_code == 200 and segunda.json()["duplicada"] is True and segunda.json()["estado"] == "cancelado"
    assert sql("SELECT porciones_disponibles FROM almuerzos WHERE id = %s", (plato,))[0]["porciones_disponibles"] == 5
    assert float(sql("SELECT stock FROM insumos WHERE id = %s", (arroz,))[0]["stock"]) == 10


def test_transiciones_contrarias_dan_409_y_no_cambian_nada(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Contrario", 4000, 5)
    enc_cancelado = _encargo(client, t, plato, cantidad=1)
    client.post(f"/api/encargos/{enc_cancelado}/cancelar", headers=auth(t["a_vendedor"]))
    assert client.post(f"/api/encargos/{enc_cancelado}/entregar", headers=auth(t["a_vendedor"]),
                       json={"medio_pago": "efectivo"}).status_code == 409
    enc_entregado = _encargo(client, t, plato, cantidad=1)
    client.post(f"/api/encargos/{enc_entregado}/entregar", headers=auth(t["a_vendedor"]), json={"medio_pago": "efectivo"})
    assert client.post(f"/api/encargos/{enc_entregado}/cancelar", headers=auth(t["a_vendedor"])).status_code == 409


def test_doble_entrega_concurrente_produce_un_solo_cobro(servidor_real, escenario):
    base, t = servidor_real, escenario["tokens"]
    with httpx.Client(base_url=base, timeout=10) as api:
        plato = crear_almuerzo(api, t["a_dueno"], "Concurrente", 3000, 5)
        enc = _encargo(api, t, plato, cantidad=1)
    barrera = threading.Barrier(2)

    def entregar(_):
        with httpx.Client(base_url=base, timeout=10) as c:
            barrera.wait()
            r = c.post(f"/api/encargos/{enc}/entregar", headers=auth(t["a_vendedor"]), json={"medio_pago": "efectivo"})
            return r.status_code, r.json()["duplicada"]

    with ThreadPoolExecutor(max_workers=2) as pool:
        resultados = list(pool.map(entregar, range(2)))
    assert sorted(d for _, d in resultados) == [False, True]
    assert all(code == 200 for code, _ in resultados)
    assert sql("SELECT count(*) AS n FROM encargos WHERE id = %s AND venta_id IS NOT NULL", (enc,))[0]["n"] == 1


# ---------------------------------------------------------- 3. cartera de fiados

def test_cartera_pendiente_es_stock_y_fiado_generado_es_flujo(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Cartera", 5000, 50)
    vender(client, t["a_vendedor"], plato, medio="fiado", cliente="Deudor 1")   # 5000
    fiado2 = vender(client, t["a_vendedor"], plato, medio="fiado", cliente="Deudor 2").json()  # 5000
    client.post(f"/api/fiados/{fiado2['id']}/pagos", headers=auth(t["a_vendedor"]),
                json={"client_uuid": nuevo_uuid(), "monto": 3000, "medio_pago": "efectivo"})
    hoy = fiado2["creado_en"][:10]
    m = client.get(f"/api/metricas?periodo=dia&fecha={hoy}", headers=auth(t["a_dueno"])).json()["metricas"]
    assert float(m["fiado_generado"]) == 10000          # generado hoy
    assert float(m["cartera_pendiente"]) == 7000         # 5000 + (5000 - 3000), a la fecha de corte
    assert float(m["cobrado"]) == 3000                   # cobro de fiados del período


def test_cartera_de_fiados_viejos_aparece_en_periodos_posteriores(escenario, client):
    from tests.fabrica import venta_historica
    local = escenario["local_a"]
    vend = escenario["usuarios"]["a_vendedor"]
    alm = sql("INSERT INTO almuerzos (local_id, nombre, precio, porciones_disponibles) VALUES (%s, 'Viejo', 1000, 0) RETURNING id", (local,))[0]["id"]
    venta_historica(local, "2025-01-15T15:00:00+00:00", 7000, "fiado", "pendiente", vend, [(alm, 1, 7000, 0)])
    dia_marzo = client.get("/api/metricas?periodo=mes&fecha=2025-03-10", headers=auth(escenario["tokens"]["a_dueno"])).json()
    assert float(dia_marzo["metricas"]["fiado_generado"]) == 0
    assert float(dia_marzo["metricas"]["cartera_pendiente"]) == 7000


# ---------------------------------------------------------- 4. guarda del seed

def test_seed_se_niega_en_produccion(monkeypatch):
    monkeypatch.setenv("ENTORNO", "produccion")
    with pytest.raises(RuntimeError, match="nunca se cargan en producción"):
        verificar_entorno(URL_TEST)
    with pytest.raises(RuntimeError):
        ejecutar(URL_TEST, dias=2, reset=True)


def test_seed_se_niega_contra_host_remoto_sin_permiso(monkeypatch):
    monkeypatch.delenv("SEED_PERMITIR_REMOTO", raising=False)
    with pytest.raises(RuntimeError, match="no es local"):
        verificar_entorno("postgresql://u:p@db.ejemplo.neon.tech:5432/prod")
    monkeypatch.setenv("SEED_PERMITIR_REMOTO", "1")
    verificar_entorno("postgresql://u:p@db.ejemplo.neon.tech:5432/dev")  # no lanza


def test_perfil_argon2_de_pruebas_es_liviano():
    from app.seguridad import _hasher
    assert _hasher.time_cost == 1 and _hasher.memory_cost == 8
