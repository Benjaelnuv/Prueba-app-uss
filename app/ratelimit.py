"""Límite de intentos de login: protección básica contra fuerza bruta.

En memoria: vale para una sola instancia de la API. Con varias instancias, usar un almacén
compartido (Redis o la propia base de datos). Ver README, sección de seguridad.
"""
import threading
import time
from collections import deque


class LimitadorLogin:
    def __init__(self, max_intentos: int, ventana_s: int, bloqueo_s: int, reloj=time.monotonic):
        self.max_intentos = max_intentos
        self.ventana_s = ventana_s
        self.bloqueo_s = bloqueo_s
        self._reloj = reloj
        self._fallos: dict[str, deque[float]] = {}
        self._bloqueos: dict[str, float] = {}
        self._lock = threading.Lock()

    def segundos_bloqueado(self, clave: str) -> int:
        """0 si la clave puede intentar; si no, los segundos que faltan para reintentar."""
        with self._lock:
            hasta = self._bloqueos.get(clave)
            if hasta is None:
                return 0
            restante = hasta - self._reloj()
            if restante <= 0:
                del self._bloqueos[clave]
                self._fallos.pop(clave, None)
                return 0
            return int(restante) + 1

    def registrar_fallo(self, clave: str, maximo: int | None = None) -> None:
        ahora = self._reloj()
        limite = maximo or self.max_intentos
        with self._lock:
            ventana = self._fallos.setdefault(clave, deque())
            ventana.append(ahora)
            while ventana and ahora - ventana[0] > self.ventana_s:
                ventana.popleft()
            if len(ventana) >= limite:
                self._bloqueos[clave] = ahora + self.bloqueo_s

    def reiniciar(self) -> None:
        with self._lock:
            self._fallos.clear()
            self._bloqueos.clear()

    def limpiar(self, clave: str) -> None:
        with self._lock:
            self._fallos.pop(clave, None)
            self._bloqueos.pop(clave, None)
