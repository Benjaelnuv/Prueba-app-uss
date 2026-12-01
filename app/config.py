"""Configuración desde variables de entorno. Nunca se guardan secretos en el código."""
import os
from dataclasses import dataclass


@dataclass(frozen=True)
class Config:
    database_url: str
    jwt_secret: str
    jwt_minutos: int = 60
    pool_min: int = 1
    pool_max: int = 10
    sse_ping_segundos: float = 15.0

    @classmethod
    def desde_entorno(cls) -> "Config":
        url = os.environ.get("DATABASE_URL")
        if not url:
            raise RuntimeError("Falta la variable DATABASE_URL")
        secreto = os.environ.get("JWT_SECRET", "")
        if len(secreto) < 32:
            raise RuntimeError("JWT_SECRET debe tener al menos 32 caracteres")
        return cls(
            database_url=url,
            jwt_secret=secreto,
            jwt_minutos=int(os.environ.get("JWT_MINUTOS", "60")),
            pool_min=int(os.environ.get("POOL_MIN", "1")),
            pool_max=int(os.environ.get("POOL_MAX", "10")),
            sse_ping_segundos=float(os.environ.get("SSE_PING_SEGUNDOS", "15")),
        )
