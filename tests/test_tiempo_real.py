"""Pruebas de SSE y concurrencia contra un servidor HTTP real (uvicorn)."""
import json
import threading
import time
import uuid
from concurrent.futures import ThreadPoolExecutor

import httpx

from tests.ayudas import auth, sql


class Lector:
    """Escucha /api/eventos en un hilo y guarda los eventos recibidos."""

    def __init__(self, base: str, token: str):
        self.base = base
        self.token = token
        self.estado = None
        self.eventos: list[dict] = []
        self.conectado = threading.Event()
        self._parar = False
        self._hilo = threading.Thread(target=self._correr, daemon=True)

    def __enter__(self):
        self._hilo.start()
        assert self.conectado.wait(5), "No se conectó al stream SSE"
        return self

    def __exit__(self, *_):
        self._parar = True
        self._hilo.join(timeout=5)

    def _correr(self):
        with httpx.Client(timeout=None) as cliente:
            with cliente.stream("GET", f"{self.base}/api/eventos", headers=auth(self.token)) as r:
                self.estado = r.status_code
                tipo = None
                for linea in r.iter_lines():
                    if self._parar:
                        break
                    if linea.startswith(": conectado"):
                        self.conectado.set()
                    elif linea.startswith("event: "):
                        tipo = linea[len("event: "):]
                    elif linea.startswith("data: ") and tipo:
                        self.eventos.append({"tipo": tipo, "datos": json.loads(linea[len("data: "):])})
                        tipo = None

    def venta_ids(self) -> list[int]:
        return [e["datos"]["id"] for e in self.eventos if e["tipo"] == "venta.creada"]


def _esperar(condicion, segundos=5.0) -> bool:
    limite = time.time() + segundos
    while time.time() < limite:
        if condicion():
            return True
        time.sleep(0.05)
    return False


def test_evento_llega_solo_al_local_que_corresponde(servidor_real, escenario):
    base = servidor_real
    t = escenario["tokens"]
    with httpx.Client(base_url=base, timeout=10) as api:
        almuerzo = api.post("/api/almuerzos", headers=auth(t["a_dueno"]),
                            json={"nombre": "Tallarines", "precio": 3800, "porciones_disponibles": 10}).json()["id"]
        with Lector(base, t["a_dueno"]) as dueno_a, Lector(base, t["b_dueno"]) as dueno_b:
            venta = api.post("/api/ventas", headers=auth(t["a_vendedor"]), json={
                "client_uuid": str(uuid.uuid4()), "medio_pago": "efectivo",
                "items": [{"almuerzo_id": almuerzo, "cantidad": 1}]})
            assert venta.status_code == 201
            id_venta = venta.json()["id"]

            assert _esperar(lambda: id_venta in dueno_a.venta_ids()), "El dueño de A no recibió la venta"
            time.sleep(2.5)  # dejar pasar varios pings para asegurar que no llega nada ajeno
            assert id_venta not in dueno_b.venta_ids(), "Fuga de eventos entre locales"


def test_sse_rechaza_sin_token_y_a_superadmin(servidor_real, escenario):
    with httpx.Client(timeout=5) as c:
        sin_token = c.get(f"{servidor_real}/api/eventos")
        assert sin_token.status_code == 401
        with c.stream("GET", f"{servidor_real}/api/eventos", headers=auth(escenario["tokens"]["sa"])) as r:
            assert r.status_code == 403


def test_reintentos_concurrentes_crean_una_sola_venta(servidor_real, escenario):
    base = servidor_real
    t = escenario["tokens"]
    with httpx.Client(base_url=base, timeout=10) as api:
        almuerzo = api.post("/api/almuerzos", headers=auth(t["a_dueno"]),
                            json={"nombre": "Sopa de verduras", "precio": 2500, "porciones_disponibles": 50}).json()["id"]
        cuerpo = {"client_uuid": str(uuid.uuid4()), "medio_pago": "efectivo",
                  "items": [{"almuerzo_id": almuerzo, "cantidad": 1}]}

        def enviar(_):
            with httpx.Client(base_url=base, timeout=10) as c:
                return c.post("/api/ventas", headers=auth(t["a_vendedor"]), json=cuerpo).status_code

        with ThreadPoolExecutor(max_workers=8) as pool:
            codigos = list(pool.map(enviar, range(8)))

    assert codigos.count(201) == 1
    assert codigos.count(200) == 7
    assert sql("SELECT count(*) AS n FROM ventas WHERE client_uuid = %s", (cuerpo["client_uuid"],))[0]["n"] == 1
