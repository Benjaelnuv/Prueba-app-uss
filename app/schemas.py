"""Esquemas de entrada. extra='forbid' rechaza campos no esperados (p. ej. local_id)."""
from datetime import datetime
from decimal import Decimal
from typing import Literal
from uuid import UUID
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import BaseModel, ConfigDict, EmailStr, Field, field_validator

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


class VentaIn(BaseModel):
    model_config = ESTRICTO
    client_uuid: UUID
    medio_pago: MedioPago
    cliente_nombre: str = Field(default="", max_length=120)
    items: list[ItemVentaIn] = Field(min_length=1, max_length=50)


class EventoVenta(BaseModel):
    id: int
    total: Decimal
    medio_pago: MedioPago
    creado_en: datetime
