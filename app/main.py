"""Fábrica de la aplicación. Arranque: uvicorn app.main:crear_app --factory"""
from contextlib import asynccontextmanager

from fastapi import FastAPI, Request

from app import contrato  # noqa: F401  (registra el contrato Decimal -> texto)
from app.config import Config
from app.db import crear_pool
from app.eventos import BusEventos
from app.ratelimit import LimitadorLogin
from app.routers import (admin, auth, cierres, encargos, eventos, exportes, fiados, inventario,
                         menu, metricas, salud, usuarios, ventas)
from app.seguridad_http import aplicar_cabeceras


def crear_app(config: Config | None = None) -> FastAPI:
    cfg = config or Config.desde_entorno()
    cfg.validar_produccion()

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

    # En producción no se publica la documentación interactiva (reduce superficie de ataque).
    ocultar_docs = cfg.es_produccion
    app = FastAPI(
        title="Mi Tienda · API multitenant",
        version="1.0.0",
        description="API para locales al paso y minimarkets. Documentación interactiva en /docs (solo desarrollo).",
        lifespan=ciclo_de_vida,
        docs_url=None if ocultar_docs else "/docs",
        redoc_url=None,
        openapi_url=None if ocultar_docs else "/openapi.json",
    )
    app.state.config = cfg
    app.state.limitador = LimitadorLogin(cfg.login_max_intentos, cfg.login_ventana_s, cfg.login_bloqueo_s)

    @app.middleware("http")
    async def cabeceras_de_seguridad(request: Request, call_next):
        respuesta = await call_next(request)
        aplicar_cabeceras(request, respuesta, cfg.confiar_proxy)
        return respuesta

    for modulo in (salud, auth, admin, usuarios, inventario, menu, ventas, encargos, fiados,
                   cierres, metricas, exportes, eventos):
        app.include_router(modulo.router)
    return app
