"""Desglose de IVA (19 %) sobre precios brutos, en Decimal exacto con redondeo half-up a centavos."""
from decimal import ROUND_HALF_UP, Decimal

TASA_IVA = Decimal("0.19")
CENTAVO = Decimal("0.01")


def desglose_iva(total_bruto: Decimal) -> tuple[Decimal, Decimal]:
    """Devuelve (neto, iva) con neto + iva == total_bruto. El precio ya incluye IVA."""
    total = Decimal(total_bruto).quantize(CENTAVO)
    neto = (total / (Decimal(1) + TASA_IVA)).quantize(CENTAVO, rounding=ROUND_HALF_UP)
    return neto, total - neto
