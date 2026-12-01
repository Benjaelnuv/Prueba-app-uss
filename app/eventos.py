"""Bus de eventos en memoria, aislado por local_id.

Cada suscriptor solo recibe eventos de su propio local. Para escalar a varias
instancias, esta misma interfaz se respalda con LISTEN/NOTIFY de PostgreSQL.
"""
import asyncio
from collections import defaultdict
from typing import Any

TAMANO_COLA = 100


class BusEventos:
    def __init__(self) -> None:
        self._suscriptores: dict[str, set[asyncio.Queue]] = defaultdict(set)

    def suscribir(self, local_id: str) -> asyncio.Queue:
        cola: asyncio.Queue = asyncio.Queue(maxsize=TAMANO_COLA)
        self._suscriptores[local_id].add(cola)
        return cola

    def cancelar(self, local_id: str, cola: asyncio.Queue) -> None:
        conjunto = self._suscriptores.get(local_id)
        if conjunto is not None:
            conjunto.discard(cola)
            if not conjunto:
                del self._suscriptores[local_id]

    def publicar(self, local_id: str, tipo: str, datos: dict[str, Any]) -> None:
        for cola in list(self._suscriptores.get(local_id, ())):
            try:
                cola.put_nowait({"tipo": tipo, "datos": datos})
            except asyncio.QueueFull:
                # Cliente muy lento: se descarta el evento; el cliente recarga al reconectar.
                pass

    def total_suscriptores(self, local_id: str) -> int:
        return len(self._suscriptores.get(local_id, ()))
