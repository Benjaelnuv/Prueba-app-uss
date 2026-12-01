"""Fiados: ventas a crédito y sus pagos parciales o totales, sin sobrepagar el saldo."""
from fastapi import APIRouter, Depends, HTTPException, Request, Response, status

from app.dependencias import Principal, requiere_roles
from app.idempotencia import buscar_idempotente, canon_decimal, hash_payload
from app.schemas import PagoFiadoIn

router = APIRouter(prefix="/api/fiados", tags=["fiados"])
operativos = requiere_roles("dueno", "vendedor")


@router.get("")
async def fiados_pendientes(request: Request, p: Principal = Depends(operativos)):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT v.id AS venta_id, v.cliente_nombre, v.creado_en, v.total,
                   COALESCE(pg.pagado, 0) AS pagado, v.total - COALESCE(pg.pagado, 0) AS saldo
            FROM ventas v
            LEFT JOIN (SELECT venta_id, SUM(monto) AS pagado FROM pagos_fiado
                       WHERE local_id = %s GROUP BY venta_id) pg ON pg.venta_id = v.id
            WHERE v.local_id = %s AND v.medio_pago = 'fiado' AND v.estado_pago = 'pendiente' AND NOT v.anulada
            ORDER BY v.creado_en
            """,
            (p.local_id, p.local_id),
        )
        return await cursor.fetchall()


@router.post("/{venta_id}/pagos")
async def registrar_pago(venta_id: int, body: PagoFiadoIn, request: Request, response: Response,
                         p: Principal = Depends(operativos)):
    huella = hash_payload({"venta_id": venta_id, "monto": canon_decimal(body.monto),
                           "medio_pago": body.medio_pago})
    async with request.app.state.pool.connection() as conn:
        async with conn.transaction():
            # Bloquear la venta serializa los pagos del mismo fiado (no hay sobrepago posible).
            cursor = await conn.execute(
                "SELECT id, total, medio_pago, anulada FROM ventas WHERE local_id = %s AND id = %s FOR UPDATE",
                (p.local_id, venta_id),
            )
            venta = await cursor.fetchone()
            if venta is None:
                raise HTTPException(status.HTTP_404_NOT_FOUND, "Venta no encontrada")
            if venta["anulada"]:
                raise HTTPException(409, "Esta venta está anulada: no admite abonos")
            if venta["medio_pago"] != "fiado":
                raise HTTPException(422, "Solo se registran pagos de ventas fiadas")

            existente = await buscar_idempotente(conn, "pagos_fiado", p.local_id, body.client_uuid, huella)
            if existente:
                response.status_code = status.HTTP_200_OK
                return {"pago_id": existente["id"], "venta_id": venta_id, "monto": existente["monto"],
                        "duplicado": True}

            cursor = await conn.execute(
                "SELECT COALESCE(SUM(monto), 0) AS pagado FROM pagos_fiado WHERE local_id = %s AND venta_id = %s",
                (p.local_id, venta_id),
            )
            saldo = venta["total"] - (await cursor.fetchone())["pagado"]
            if saldo <= 0:
                raise HTTPException(409, "Este fiado ya está pagado")
            if body.monto > saldo:
                raise HTTPException(422, f"El monto supera el saldo pendiente ({saldo})")

            cursor = await conn.execute(
                """
                INSERT INTO pagos_fiado (local_id, client_uuid, venta_id, monto, medio_pago, payload_hash)
                VALUES (%s, %s, %s, %s, %s, %s) RETURNING id
                """,
                (p.local_id, body.client_uuid, venta_id, body.monto, body.medio_pago, huella),
            )
            pago = await cursor.fetchone()
            if body.monto == saldo:
                await conn.execute(
                    "UPDATE ventas SET estado_pago = 'pagado' WHERE local_id = %s AND id = %s",
                    (p.local_id, venta_id),
                )

    response.status_code = status.HTTP_201_CREATED
    return {"pago_id": pago["id"], "venta_id": venta_id, "monto": body.monto,
            "saldo_restante": saldo - body.monto, "duplicado": False}
