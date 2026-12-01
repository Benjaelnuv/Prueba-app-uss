"""Registro tributario liviano: RUT chileno, desglose de IVA, compatibilidad y CSV."""
import csv
import io
from datetime import datetime
from decimal import Decimal
from zoneinfo import ZoneInfo

import pytest

from app.rut import calcular_dv, normalizar_rut, rut_valido
from app.tributario import desglose_iva
from tests.ayudas import auth, sql
from tests.fabrica import crear_almuerzo, nuevo_uuid, vender

HOY = datetime.now(ZoneInfo("America/Santiago")).date().isoformat()


# ---------------------------------------------------------------- RUT (módulo 11)

@pytest.mark.parametrize("entrada,esperado", [
    ("12.345.678-5", "12345678-5"),
    ("12345678-5", "12345678-5"),
    ("12345678 5", "12345678-5"),
    ("6.000.000-k", "6000000-K"),       # DV K y minúscula
    ("6000000K", "6000000-K"),          # sin guion
    ("11.111.111-1", "11111111-1"),
    (" 7.000.000-8 ", "7000000-8"),
])
def test_rut_valido_se_normaliza(entrada, esperado):
    assert normalizar_rut(entrada) == esperado
    assert rut_valido(entrada)


@pytest.mark.parametrize("entrada", [
    "12.345.678-4",      # DV incorrecto
    "6000000-9",         # DV incorrecto con cuerpo que da K
    "1234567",           # sin DV
    "12.345.678-",       # DV vacío
    "AB345678-5",        # letras en el cuerpo
    "123-4",             # muy corto
    "",
    "12345678-KK",
])
def test_rut_invalido_se_rechaza(entrada):
    with pytest.raises(ValueError):
        normalizar_rut(entrada)
    assert not rut_valido(entrada)


def test_calculo_del_digito_verificador_con_k():
    assert calcular_dv("6000000") == "K"
    assert calcular_dv("12345678") == "5"


# ---------------------------------------------------------------- desglose de IVA

@pytest.mark.parametrize("bruto,neto,iva", [
    ("1190", "1000.00", "190.00"),
    ("100", "84.03", "15.97"),
    ("10.01", "8.41", "1.60"),
    ("0", "0.00", "0.00"),
])
def test_desglose_iva_exacto_y_suma_cuadra(bruto, neto, iva):
    n, i = desglose_iva(Decimal(bruto))
    assert str(n) == neto and str(i) == iva
    assert n + i == Decimal(bruto).quantize(Decimal("0.01"))


# ---------------------------------------------------------------- API de ventas

def test_venta_sin_campos_tributarios_sigue_funcionando_y_queda_interno(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Legado", 1190, 10)
    r = vender(client, t["a_vendedor"], plato)          # payload de la Fase 4
    assert r.status_code == 201
    fila = sql("SELECT tipo_documento, folio_documento, rut_cliente, neto, iva FROM ventas WHERE id = %s", (r.json()["id"],))[0]
    assert fila["tipo_documento"] == "interno" and fila["rut_cliente"] is None and fila["folio_documento"] is None
    assert str(fila["neto"]) == "1000.00" and str(fila["iva"]) == "190.00"


def test_boleta_con_folio_y_sin_rut(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Boleta", 2380, 10)
    r = client.post("/api/ventas", headers=auth(t["a_vendedor"]), json={
        "client_uuid": nuevo_uuid(), "medio_pago": "efectivo", "tipo_documento": "boleta",
        "folio_documento": "000123", "items": [{"almuerzo_id": plato, "cantidad": 1}]})
    assert r.status_code == 201
    fila = sql("SELECT tipo_documento, folio_documento, rut_cliente FROM ventas WHERE id = %s", (r.json()["id"],))[0]
    assert fila["tipo_documento"] == "boleta" and fila["folio_documento"] == "000123" and fila["rut_cliente"] is None


def test_factura_exige_rut_valido_y_lo_normaliza(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Factura", 1190, 10)
    base = {"medio_pago": "transferencia", "tipo_documento": "factura", "items": [{"almuerzo_id": plato, "cantidad": 1}]}
    assert client.post("/api/ventas", headers=auth(t["a_vendedor"]), json={**base, "client_uuid": nuevo_uuid()}).status_code == 422
    assert client.post("/api/ventas", headers=auth(t["a_vendedor"]), json={**base, "client_uuid": nuevo_uuid(),
                       "rut_cliente": "12.345.678-4"}).status_code == 422          # DV malo
    ok = client.post("/api/ventas", headers=auth(t["a_vendedor"]), json={**base, "client_uuid": nuevo_uuid(),
                     "rut_cliente": "12.345.678-5", "folio_documento": "F-77"})
    assert ok.status_code == 201
    fila = sql("SELECT rut_cliente FROM ventas WHERE id = %s", (ok.json()["id"],))[0]
    assert fila["rut_cliente"] == "12345678-5"


def test_rut_invalido_en_boleta_tambien_se_rechaza(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Rut boleta", 1000, 10)
    r = client.post("/api/ventas", headers=auth(t["a_vendedor"]), json={
        "client_uuid": nuevo_uuid(), "medio_pago": "efectivo", "tipo_documento": "boleta",
        "rut_cliente": "1-1", "items": [{"almuerzo_id": plato, "cantidad": 1}]})
    assert r.status_code == 422


def test_tipo_de_documento_desconocido_se_rechaza(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Tipo", 1000, 10)
    r = client.post("/api/ventas", headers=auth(t["a_vendedor"]), json={
        "client_uuid": nuevo_uuid(), "medio_pago": "efectivo", "tipo_documento": "nota_credito",
        "items": [{"almuerzo_id": plato, "cantidad": 1}]})
    assert r.status_code == 422


def test_reintento_de_venta_antigua_sigue_siendo_idempotente(client, escenario):
    """Un payload sin campos tributarios, reenviado, devuelve el original (no es un conflicto)."""
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Reintento", 1000, 10)
    uid = nuevo_uuid()
    primera = vender(client, t["a_vendedor"], plato, uuid=uid)
    segunda = vender(client, t["a_vendedor"], plato, uuid=uid)
    assert primera.status_code == 201 and segunda.status_code == 200
    assert segunda.json()["id"] == primera.json()["id"]


def test_entrega_de_encargo_puede_emitir_boleta(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Encargo boleta", 2000, 10)
    enc = client.post("/api/encargos", headers=auth(t["a_vendedor"]), json={
        "client_uuid": nuevo_uuid(), "cliente_nombre": "Cliente Boleta", "hora_retiro": "2030-01-01T13:00:00-03:00",
        "modalidad": "llevar", "items": [{"almuerzo_id": plato, "cantidad": 1}]}).json()
    r = client.post(f"/api/encargos/{enc['id']}/entregar", headers=auth(t["a_vendedor"]),
                    json={"medio_pago": "efectivo", "tipo_documento": "boleta", "folio_documento": "B-9"})
    assert r.status_code == 200
    fila = sql("SELECT tipo_documento, folio_documento, neto, iva FROM ventas WHERE id = %s", (r.json()["venta_id"],))[0]
    assert fila["tipo_documento"] == "boleta" and fila["folio_documento"] == "B-9"
    assert str(fila["neto"]) == "1680.67" and str(fila["iva"]) == "319.33"


# ---------------------------------------------------------------- CSV tributario

def test_csv_incluye_columnas_tributarias_y_neutraliza_formulas(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "CSV trib", 1190, 10)
    client.post("/api/ventas", headers=auth(t["a_vendedor"]), json={
        "client_uuid": nuevo_uuid(), "medio_pago": "transferencia", "tipo_documento": "factura",
        "rut_cliente": "12.345.678-5", "folio_documento": "=HYPERLINK(\"x\")",
        "items": [{"almuerzo_id": plato, "cantidad": 1}]})
    r = client.get(f"/api/exportes/ventas.csv?desde={HOY}&hasta={HOY}", headers=auth(t["a_dueno"]))
    filas = list(csv.DictReader(io.StringIO(r.content.decode("utf-8-sig"))))
    assert {"tipo_documento", "folio_documento", "rut_cliente", "neto", "iva"} <= set(filas[0].keys())
    factura = next(f for f in filas if f["tipo_documento"] == "factura")
    assert factura["rut_cliente"] == "12345678-5"
    assert factura["neto"] == "1000.00" and factura["iva"] == "190.00"
    assert factura["folio_documento"].startswith("'=")       # neutralizado, no ejecutable
