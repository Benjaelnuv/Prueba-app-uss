"""Esquemas de entrada. extra='forbid' rechaza campos no esperados (p. ej. local_id)."""
from datetime import date, datetime
from decimal import Decimal
from typing import Literal
from uuid import UUID
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import BaseModel, ConfigDict, EmailStr, Field, field_validator, model_validator

ESTRICTO = ConfigDict(extra="forbid", str_strip_whitespace=True)
RolOperativo = Literal["dueno", "vendedor"]
MedioPago = Literal["efectivo", "transferencia", "tarjeta", "fiado"]


class LoginIn(BaseModel):
    model_config = ESTRICTO
    email: EmailStr
    password: str = Field(min_length=1, max_length=200)


class LocalIn(BaseModel):
    model_config = ESTRICTO
    nombre: str = Field(min_length=2, max_length=120)
    zona_horaria: str = "America/Santiago"
    plan: Literal["basico", "pro"] = "basico"

    @field_validator("zona_horaria")
    @classmethod
    def zona_valida(cls, valor: str) -> str:
        try:
            ZoneInfo(valor)
        except (ZoneInfoNotFoundError, ValueError):
            raise ValueError("Zona horaria IANA inválida")
        return valor


class EstadoLocalIn(BaseModel):
    model_config = ESTRICTO
    estado: Literal["activo", "suspendido"]


class UsuarioIn(BaseModel):
    model_config = ESTRICTO
    email: EmailStr
    password: str = Field(min_length=10, max_length=200)


class UsuarioLocalIn(UsuarioIn):
    rol: RolOperativo


class InsumoIn(BaseModel):
    model_config = ESTRICTO
    nombre: str = Field(min_length=2, max_length=120)
    unidad: str = Field(default="unidad", max_length=30)
    stock: Decimal = Field(default=Decimal(0), ge=0)
    stock_minimo: Decimal = Field(default=Decimal(0), ge=0)
    costo_unitario: Decimal = Field(default=Decimal(0), ge=0)


class AlmuerzoIn(BaseModel):
    model_config = ESTRICTO
    nombre: str = Field(min_length=2, max_length=120)
    descripcion: str = Field(default="", max_length=500)
    precio: Decimal = Field(ge=0)
    porciones_disponibles: int = Field(default=0, ge=0)


class ItemVentaIn(BaseModel):
    model_config = ESTRICTO
    almuerzo_id: int = Field(gt=0)
    cantidad: int = Field(gt=0, le=50)


TipoDocumento = Literal["interno", "boleta", "factura"]


def _validar_documento(tipo: str, folio: str | None, rut: str | None) -> tuple[str | None, str | None]:
    """Valida y normaliza el RUT. Factura exige RUT válido; en los demás tipos, si viene, debe ser válido."""
    from app.rut import normalizar_rut
    rut_normalizado = None
    if rut is not None and rut.strip():
        try:
            rut_normalizado = normalizar_rut(rut)
        except ValueError as e:
            raise ValueError(str(e))
    if tipo == "factura" and rut_normalizado is None:
        raise ValueError("Para factura se requiere el RUT del cliente")
    folio_limpio = folio.strip() if folio and folio.strip() else None
    return folio_limpio, rut_normalizado


class VentaIn(BaseModel):
    model_config = ESTRICTO
    client_uuid: UUID
    medio_pago: MedioPago
    cliente_nombre: str = Field(default="", max_length=120)
    items: list[ItemVentaIn] = Field(min_length=1, max_length=50)
    tipo_documento: TipoDocumento = "interno"
    folio_documento: str | None = Field(default=None, max_length=20)
    rut_cliente: str | None = Field(default=None, max_length=12)

    @model_validator(mode="after")
    def documento_valido(self):
        folio, rut = _validar_documento(self.tipo_documento, self.folio_documento, self.rut_cliente)
        self.folio_documento = folio
        self.rut_cliente = rut
        return self

    def campos_tributarios_no_default(self) -> bool:
        return self.tipo_documento != "interno" or self.folio_documento is not None or self.rut_cliente is not None


class EventoVenta(BaseModel):
    id: int
    total: Decimal
    medio_pago: MedioPago
    creado_en: datetime


# ----------------------------------------------------------- Fase 2: operación rural

class EncargoIn(BaseModel):
    model_config = ESTRICTO
    client_uuid: UUID
    cliente_nombre: str = Field(min_length=2, max_length=120)
    hora_retiro: datetime
    modalidad: Literal["servir", "llevar"]
    items: list[ItemVentaIn] = Field(min_length=1, max_length=50)

    @field_validator("hora_retiro")
    @classmethod
    def con_zona(cls, valor: datetime) -> datetime:
        if valor.tzinfo is None:
            raise ValueError("hora_retiro debe incluir zona horaria (ej. 2025-05-12T13:00:00-04:00)")
        return valor


class EntregaIn(BaseModel):
    model_config = ESTRICTO
    medio_pago: MedioPago
    tipo_documento: TipoDocumento = "interno"
    folio_documento: str | None = Field(default=None, max_length=20)
    rut_cliente: str | None = Field(default=None, max_length=12)

    @model_validator(mode="after")
    def documento_valido(self):
        folio, rut = _validar_documento(self.tipo_documento, self.folio_documento, self.rut_cliente)
        self.folio_documento = folio
        self.rut_cliente = rut
        return self


class PagoFiadoIn(BaseModel):
    model_config = ESTRICTO
    client_uuid: UUID
    monto: Decimal = Field(gt=0, max_digits=12, decimal_places=2)
    medio_pago: Literal["efectivo", "transferencia", "tarjeta"]


class MovimientoIn(BaseModel):
    model_config = ESTRICTO
    client_uuid: UUID
    insumo_id: int = Field(gt=0)
    tipo: Literal["entrada", "salida", "merma"]
    cantidad: Decimal = Field(gt=0, max_digits=12, decimal_places=3)
    nota: str = Field(default="", max_length=200)


class IngredienteIn(BaseModel):
    model_config = ESTRICTO
    insumo_id: int = Field(gt=0)
    cantidad: Decimal = Field(gt=0, max_digits=12, decimal_places=3)


class RecetaIn(BaseModel):
    model_config = ESTRICTO
    ingredientes: list[IngredienteIn] = Field(max_length=50)


class AlmuerzoPatch(BaseModel):
    model_config = ESTRICTO
    precio: Decimal | None = Field(default=None, ge=0)
    descripcion: str | None = Field(default=None, max_length=500)
    activo: bool | None = None


class InsumoPatch(BaseModel):
    model_config = ESTRICTO
    costo_unitario: Decimal | None = Field(default=None, ge=0)
    stock_minimo: Decimal | None = Field(default=None, ge=0)


class PorcionMenuIn(BaseModel):
    model_config = ESTRICTO
    almuerzo_id: int = Field(gt=0)
    porciones: int = Field(ge=0, le=1000)


class MenuIn(BaseModel):
    model_config = ESTRICTO
    porciones: list[PorcionMenuIn] = Field(min_length=1, max_length=100)


class CierreIn(BaseModel):
    model_config = ESTRICTO
    fecha: date | None = None
