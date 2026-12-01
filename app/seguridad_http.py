"""Cabeceras de seguridad y detección de IP/HTTPS detrás de un proxy (Render, Railway, Nginx...)."""
from fastapi import Request


def ip_cliente(request: Request, confiar_proxy: bool) -> str:
    """IP real del cliente. Solo se lee X-Forwarded-For si el proxy es de confianza (CONFIAR_PROXY=1)."""
    if confiar_proxy:
        reenviada = request.headers.get("x-forwarded-for")
        if reenviada:
            return reenviada.split(",")[0].strip()
    return request.client.host if request.client else "desconocida"


def es_https(request: Request, confiar_proxy: bool) -> bool:
    if request.url.scheme == "https":
        return True
    return confiar_proxy and request.headers.get("x-forwarded-proto", "").lower() == "https"


def aplicar_cabeceras(request: Request, response, confiar_proxy: bool) -> None:
    response.headers.setdefault("X-Content-Type-Options", "nosniff")
    response.headers.setdefault("X-Frame-Options", "DENY")
    response.headers.setdefault("Referrer-Policy", "no-referrer")
    response.headers.setdefault("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
    if es_https(request, confiar_proxy):
        response.headers.setdefault("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
    if request.url.path.startswith("/api/"):
        response.headers.setdefault("Cache-Control", "no-store")
