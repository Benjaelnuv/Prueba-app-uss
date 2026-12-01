"""Contrato de serialización JSON.

Todo Decimal (montos, cantidades, costos) sale como string decimal exacto, por ejemplo
"1794867.80". Nunca como float, para no perder centavos ni precisión.
Excepción deliberada: los porcentajes (margen_pct, variacion_pct) y ratios son números,
porque no son montos.
"""
from decimal import Decimal

from fastapi.encoders import ENCODERS_BY_TYPE


def decimal_a_texto(valor: Decimal) -> str:
    return format(valor, "f")


ENCODERS_BY_TYPE[Decimal] = decimal_a_texto


CENTAVO = Decimal("0.01")


def dinero(valor) -> Decimal:
    """Normaliza un monto a 2 decimales (p. ej. 0 -> 0.00). Usar en todo total que salga por API."""
    return Decimal(str(valor)).quantize(CENTAVO)
