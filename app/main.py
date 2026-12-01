"""Fábrica de la aplicación. Arranque: uvicorn app.main:crear_app --factory"""
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app import contrato  # noqa: F401  (registra el contrato Decimal -> texto)
from app.config import Config
from app.db import crear_pool
from app.eventos import BusEventos
from app.routers import (admin, auth, cierres, encargos, eventos, exportes, fiados, inventario,
                         menu, metricas, salud, usuarios, ventas)


def crear_app(config: Config | None = None) -> FastAPI:
    cfg = config or Config.desde_entorno()

    @asynccontextmanager
    async def ciclo_de_vida(app: FastAPI):
        pool = crear_pool(cfg.database_url, cfg.pool_min, cfg.pool_max)
        await pool.open(wait=True)
        app.state.pool = pool
        app.state.bus = BusEventos()
        try:
            yield
        finally:
            await pool.close()

    app = FastAPI(
        title="Mi Tienda · API multitenant",
        version="1.0.0",
        description="API para locales al paso y minimarkets. Documentación interactiva en /docs.",
        lifespan=ciclo_de_vida,
    )
    app.state.config = cfg
    for modulo in (salud, auth, admin, usuarios, inventario, menu, ventas, encargos, fiados,
                   cierres, metricas, exportes, eventos):
        app.include_router(modulo.router)
    return app
