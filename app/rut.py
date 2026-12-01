"""RUT chileno: validación por módulo 11 y normalización a "NNNNNNNN-D" (sin puntos, DV en mayúscula)."""
import re

_LIMPIO = re.compile(r"^(\d{7,8})-?([0-9kK])$")


def calcular_dv(cuerpo: str) -> str:
    """Dígito verificador por módulo 11 con series 2..7 de derecha a izquierda."""
    suma = 0
    factor = 2
    for digito in reversed(cuerpo):
        suma += int(digito) * factor
        factor = factor + 1 if factor < 7 else 2
    resto = 11 - (suma % 11)
    if resto == 11:
        return "0"
    if resto == 10:
        return "K"
    return str(resto)


def normalizar_rut(texto: str) -> str:
    """'12.345.678-5', '12345678-5', '12345678k' -> '12345678-5' / '...-K'. Lanza ValueError si no es válido."""
    if not isinstance(texto, str):
        raise ValueError("El RUT debe ser texto")
    limpio = texto.strip().replace(".", "").replace(" ", "")
    coincide = _LIMPIO.match(limpio)
    if not coincide:
        raise ValueError("Formato de RUT inválido (ej. 12.345.678-5)")
    cuerpo, dv = coincide.group(1), coincide.group(2).upper()
    if calcular_dv(cuerpo) != dv:
        raise ValueError("El dígito verificador del RUT no es válido")
    return f"{cuerpo}-{dv}"


def rut_valido(texto: str) -> bool:
    try:
        normalizar_rut(texto)
        return True
    except ValueError:
        return False
