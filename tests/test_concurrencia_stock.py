"""Concurrencia real contra servidor HTTP: el descuento de porciones e insumos es atómico."""
import threading
from concurrent.futures import ThreadPoolExecutor

import httpx

from tests.ayudas import auth, sql
from tests.fabrica import crear_almuerzo, crear_insumo, fijar_receta, nuevo_uuid


def _disparar_simultaneo(base, token, cuerpos):
    """Lanza todas las peticiones a la vez (barrera) y devuelve los códigos de estado."""
    barrera = threading.Barrier(len(cuerpos))

    def enviar(cuerpo):
        with httpx.Client(base_url=base, timeout=15) as c:
            barrera.wait()
            return c.post("/api/ventas", headers=auth(token), json=cuerpo).status_code

    with ThreadPoolExecutor(max_workers=len(cuerpos)) as pool:
        return list(pool.map(enviar, cuerpos))


def _cuerpo(almuerzo_id, cantidad=1):
    return {"client_uuid": nuevo_uuid(), "medio_pago": "efectivo",
            "items": [{"almuerzo_id": almuerzo_id, "cantidad": cantidad}]}


def test_dos_ventas_simultaneas_por_la_ultima_porcion(servidor_real, escenario):
    base, t = servidor_real, escenario["tokens"]
    with httpx.Client(base_url=base, timeout=10) as api:
        ultima = crear_almuerzo(api, t["a_dueno"], "Última porción", 4000, 1)

    codigos = _disparar_simultaneo(base, t["a_vendedor"], [_cuerpo(ultima), _cuerpo(ultima)])

    assert sorted(codigos) == [201, 409]
    assert sql("SELECT porciones_disponibles FROM almuerzos WHERE id = %s", (ultima,))[0]["porciones_disponibles"] == 0
    assert sql("SELECT count(*) AS n FROM venta_items WHERE almuerzo_id = %s", (ultima,))[0]["n"] == 1


def test_diez_ventas_simultaneas_respetan_el_cupo_exacto(servidor_real, escenario):
    base, t = servidor_real, escenario["tokens"]
    with httpx.Client(base_url=base, timeout=10) as api:
        plato = crear_almuerzo(api, t["a_dueno"], "Cupo 3", 3000, 3)

    codigos = _disparar_simultaneo(base, t["a_vendedor"], [_cuerpo(plato) for _ in range(10)])

    assert codigos.count(201) == 3
    assert codigos.count(409) == 7
    assert sql("SELECT porciones_disponibles FROM almuerzos WHERE id = %s", (plato,))[0]["porciones_disponibles"] == 0


def test_stock_de_insumo_nunca_queda_negativo(servidor_real, escenario):
    base, t = servidor_real, escenario["tokens"]
    with httpx.Client(base_url=base, timeout=10) as api:
        arroz = crear_insumo(api, t["a_dueno"], "Arroz cupo", 3, 100)
        plato = crear_almuerzo(api, t["a_dueno"], "Arroz graneado", 3000, 50)
        fijar_receta(api, t["a_dueno"], plato, [(arroz, 2)])  # 3 de stock = solo 1 porción completa

    codigos = _disparar_simultaneo(base, t["a_vendedor"], [_cuerpo(plato), _cuerpo(plato)])

    assert sorted(codigos) == [201, 409]
    stock = sql("SELECT stock FROM insumos WHERE id = %s", (arroz,))[0]["stock"]
    assert float(stock) == 1.0
    # El 409 revirtió todo: la porción no quedó descontada a medias
    assert sql("SELECT porciones_disponibles FROM almuerzos WHERE id = %s", (plato,))[0]["porciones_disponibles"] == 49
