"""Configuración desde variables de entorno. Nunca se guardan secretos en el código."""
import os
from dataclasses import dataclass, field

ENTORNOS_PRODUCCION = {"produccion", "production", "prod"}
MARCAS_INSEGURAS = ("cambie", "demo", "ejemplo", "changeme", "secreto-de", "password")


class ConfigInsegura(RuntimeError):
    """Configuración no apta para producción. Se detecta al arrancar, no en mitad de una venta."""


@dataclass(frozen=True)
class Config:
    database_url: str
    jwt_secret: str
    jwt_minutos: int = 60
    pool_min: int = 1
    pool_max: int = 10
    sse_ping_segundos: float = 15.0
    entorno: str = "desarrollo"
    jwt_secretos_anteriores: tuple[str, ...] = field(default=())
    login_max_intentos: int = 5
    login_ventana_s: int = 900
    login_bloqueo_s: int = 900
    login_max_por_ip: int = 50
    confiar_proxy: bool = False

    @property
    def es_produccion(self) -> bool:
        return self.entorno.lower() in ENTORNOS_PRODUCCION

    def secretos_validos(self) -> list[str]:
        """El secreto actual firma; los anteriores solo sirven para verificar tokens emitidos antes de la rotación."""
        return [self.jwt_secret, *self.jwt_secretos_anteriores]

    def validar_produccion(self) -> None:
        """Lanza ConfigInsegura si la configuración no es apta para producción. No-op en desarrollo."""
        if not self.es_produccion:
            return
        problemas = []
        s = self.jwt_secret
        if len(s) < 32:
            problemas.append("JWT_SECRET debe tener al menos 32 caracteres")
        if len(set(s)) < 10:
            problemas.append("JWT_SECRET tiene muy poca variedad de caracteres")
        if any(marca in s.lower() for marca in MARCAS_INSEGURAS):
            problemas.append("JWT_SECRET parece un valor de ejemplo")
        if any(len(a) < 32 for a in self.jwt_secretos_anteriores):
            problemas.append("Los JWT_SECRETS_ANTERIORES también deben tener 32 caracteres o más")
        if "sslmode=require" not in self.database_url and "sslmode=verify" not in self.database_url:
            problemas.append("DATABASE_URL debe usar sslmode=require en producción")
        if not 5 <= self.jwt_minutos <= 480:
            problemas.append("JWT_MINUTOS debe estar entre 5 y 480 en producción")
        if problemas:
            raise ConfigInsegura("Configuración insegura para producción: " + "; ".join(problemas))

    @classmethod
    def desde_entorno(cls) -> "Config":
        url = os.environ.get("DATABASE_URL")
        if not url:
            raise RuntimeError("Falta la variable DATABASE_URL")
        secreto = os.environ.get("JWT_SECRET", "")
        if len(secreto) < 32:
            raise RuntimeError("JWT_SECRET debe tener al menos 32 caracteres")
        anteriores = tuple(s.strip() for s in os.environ.get("JWT_SECRETS_ANTERIORES", "").split(",") if s.strip())
        cfg = cls(
            database_url=url,
            jwt_secret=secreto,
            jwt_minutos=int(os.environ.get("JWT_MINUTOS", "60")),
            pool_min=int(os.environ.get("POOL_MIN", "1")),
            pool_max=int(os.environ.get("POOL_MAX", "10")),
            sse_ping_segundos=float(os.environ.get("SSE_PING_SEGUNDOS", "15")),
            entorno=os.environ.get("ENTORNO", "desarrollo"),
            jwt_secretos_anteriores=anteriores,
            confiar_proxy=os.environ.get("CONFIAR_PROXY", "0") == "1",
        )
        cfg.validar_produccion()
        return cfg
