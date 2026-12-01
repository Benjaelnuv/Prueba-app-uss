from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

router = APIRouter(tags=["sistema"])


@router.get("/health")
async def health(request: Request):
    try:
        async with request.app.state.pool.connection() as conn:
            cursor = await conn.execute("SELECT COALESCE(MAX(version), 0) AS version FROM schema_migrations")
            fila = await cursor.fetchone()
        return {"status": "ok", "base_de_datos": "ok", "migracion": fila["version"]}
    except Exception:
        return JSONResponse(
            status_code=503,
            content={"status": "error", "base_de_datos": "inaccesible"},
        )
