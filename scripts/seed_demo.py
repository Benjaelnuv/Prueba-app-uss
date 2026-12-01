"""Datos de demostración realistas: 2 locales rurales con historia de N días (por defecto 90).

Uso:  DATABASE_URL=... python -m scripts.seed_demo [--dias 90] [--reset]

Genera ventas, ítems con costo congelado, consumos, encargos, fiados y pagos, mermas,
cierres de caja y un alza de precios/costos a mitad del período (para demostrar que
el histórico no cambia). El stock inicial se calibra para que el stock final sea el
esperado (algunos insumos quedan bajo el mínimo para mostrar alertas).
Todas las cuentas demo usan la contraseña DEMO_PASSWORD; no usar en producción.
"""
import argparse
import os
import random
import sys
import uuid
from datetime import date, datetime, timedelta
from decimal import Decimal
from zoneinfo import ZoneInfo

import psycopg

from app.migrador import migrar
from app.seguridad import hashear_password

DEMO_PASSWORD = "demo-clave-2025"
CAMBIO_PRECIOS_DESDE = 60   # días desde el inicio en que suben los precios de venta (+8 %)
CAMBIO_COSTOS_DESDE = 45    # días desde el inicio en que suben los costos de insumos (+10 %)

LOCALES = [
    {
        "nombre": "Restaurant El Cruce (Ruta 5 Sur, km 312)",
        "zona": "America/Santiago",
        "ventas_dia_semana": 26, "ventas_fin_semana": 16,
        "pesos_medio": [45, 25, 15, 15],   # efectivo, transferencia, tarjeta, fiado
        "usuarios": ("dueno@elcruce.demo", "vendedor@elcruce.demo"),
        "insumos": {  # nombre: (unidad, costo base, stock mínimo, reserva final)
            "Pollo": ("kg", 3500, 4, 6), "Vacuno": ("kg", 6900, 3, 4), "Arroz": ("kg", 1200, 5, 9),
            "Aceite": ("L", 2500, 2, 3), "Cebolla": ("kg", 900, 3, 4), "Papa": ("kg", 700, 5, 8),
            "Choclo": ("unidad", 800, 6, 30), "Porotos": ("kg", 2200, 3, 2), "Longaniza": ("kg", 5200, 2, 1),
            "Lentejas": ("kg", 1800, 2, 3), "Carne picada": ("kg", 6200, 3, 1),
        },
        "almuerzos": {  # nombre: (precio base, descripción, receta por porción, peso de venta)
            "Pollo asado con arroz": (4500, "Cuarto de pollo, arroz graneado y ensalada",
                                      {"Pollo": "0.25", "Arroz": "0.08", "Aceite": "0.01"}, 25),
            "Cazuela de vacuno": (5000, "Caldo casero con verduras y choclo",
                                  {"Vacuno": "0.20", "Papa": "0.15", "Choclo": "1", "Cebolla": "0.05"}, 20),
            "Porotos granados": (3800, "De temporada, con longaniza",
                                 {"Porotos": "0.15", "Longaniza": "0.05", "Cebolla": "0.03", "Aceite": "0.01"}, 20),
            "Lentejas con longaniza": (3500, "Guiso de lentejas",
                                       {"Lentejas": "0.12", "Longaniza": "0.06", "Cebolla": "0.03"}, 10),
            "Pastel de choclo": (4200, "Pino de vacuno y choclo",
                                 {"Carne picada": "0.12", "Choclo": "1", "Cebolla": "0.04"}, 15),
        },
    },
    {
        "nombre": "Minimarket Los Robles (Ruta 9, km 40)",
        "zona": "America/Punta_Arenas",
        "ventas_dia_semana": 22, "ventas_fin_semana": 14,
        "pesos_medio": [60, 20, 15, 5],
        "usuarios": ("dueno@losrobles.demo", "vendedor@losrobles.demo"),
        "insumos": {
            "Pan": ("unidad", 250, 20, 22), "Vienesa": ("unidad", 350, 20, 24), "Palta": ("unidad", 800, 6, 2),
            "Tomate": ("kg", 1500, 3, 4), "Lomo": ("kg", 9500, 2, 1), "Lechuga": ("unidad", 600, 4, 1),
            "Pino": ("kg", 6500, 3, 4), "Masa empanada": ("unidad", 300, 20, 25),
            "Café": ("kg", 14000, 1, 2), "Leche": ("L", 1100, 6, 9),
        },
        "almuerzos": {
            "Completo italiano": (2500, "Vienesa, palta y tomate",
                                  {"Pan": "1", "Vienesa": "1", "Palta": "0.5", "Tomate": "0.05"}, 40),
            "Sándwich de lomo": (3900, "Lomo, lechuga y tomate",
                                 {"Pan": "1", "Lomo": "0.15", "Lechuga": "0.2", "Tomate": "0.05"}, 20),
            "Empanada de pino": (1800, "Horneada en el local",
                                 {"Masa empanada": "1", "Pino": "0.09"}, 25),
            "Café con leche": (1500, "Tamaño grande",
                               {"Café": "0.01", "Leche": "0.2"}, 15),
        },
    },
]

NOMBRES = ["Juana Pérez", "Pedro Soto", "Rosa Mella", "Hernán Díaz", "Carmen Vega", "Luis Araya",
           "Marta Núñez", "Jorge Tapia", "Elena Ruiz", "Felipe Cáceres"]
HORAS = [(11, 2), (12, 20), (13, 25), (14, 15), (15, 8), (16, 5), (18, 6), (19, 8), (20, 6), (21, 5)]


def _dec(valor, cuantos=3) -> Decimal:
    return Decimal(valor).quantize(Decimal(1).scaleb(-cuantos))


def _hora(rnd, dia: date, zona: str, hh_min=None, hh_max=None) -> datetime:
    if hh_min is None:
        hora = rnd.choices([h for h, _ in HORAS], weights=[w for _, w in HORAS])[0]
    else:
        hora = rnd.randint(hh_min, hh_max)
    return datetime(dia.year, dia.month, dia.day, hora, rnd.randint(0, 59), tzinfo=ZoneInfo(zona))


def _precio(base: int, dia_idx: int) -> Decimal:
    if dia_idx >= CAMBIO_PRECIOS_DESDE:
        return Decimal(round(base * 1.08 / 50) * 50)
    return Decimal(base)


def _costo(base: int, dia_idx: int) -> Decimal:
    if dia_idx >= CAMBIO_COSTOS_DESDE:
        return Decimal(round(base * 1.10))
    return Decimal(base)


def _insertar_local(conn, cfg: dict, dias: int, rnd: random.Random) -> dict:
    zona = cfg["zona"]
    hoy = datetime.now(ZoneInfo(zona)).date()
    inicio = hoy - timedelta(days=dias)
    local_id = conn.execute("INSERT INTO locales (nombre, zona_horaria, plan) VALUES (%s, %s, 'pro') RETURNING id",
                            (cfg["nombre"], zona)).fetchone()[0]
    clave = hashear_password(DEMO_PASSWORD)
    dueno_id, vendedor_id = (conn.execute(
        "INSERT INTO usuarios (local_id, email, password_hash, rol) VALUES (%s, %s, %s, %s) RETURNING id",
        (local_id, correo, clave, rol)).fetchone()[0]
        for correo, rol in ((cfg["usuarios"][0], "dueno"), (cfg["usuarios"][1], "vendedor")))

    insumo_id = {}
    for nombre, (unidad, costo, minimo, _) in cfg["insumos"].items():
        insumo_id[nombre] = conn.execute(
            """INSERT INTO insumos (local_id, nombre, unidad, stock, stock_minimo, costo_unitario)
               VALUES (%s, %s, %s, 0, %s, %s) RETURNING id""",
            (local_id, nombre, unidad, minimo, costo)).fetchone()[0]

    almuerzo_id, receta = {}, {}
    for nombre, (precio, descripcion, ingredientes, _) in cfg["almuerzos"].items():
        almuerzo_id[nombre] = conn.execute(
            """INSERT INTO almuerzos (local_id, nombre, descripcion, precio, porciones_disponibles)
               VALUES (%s, %s, %s, %s, 0) RETURNING id""",
            (local_id, nombre, descripcion, precio)).fetchone()[0]
        receta[nombre] = ingredientes
        for ins, cant in ingredientes.items():
            conn.execute("INSERT INTO receta (local_id, almuerzo_id, insumo_id, cantidad) VALUES (%s, %s, %s, %s)",
                         (local_id, almuerzo_id[nombre], insumo_id[ins], _dec(cant)))

    base_precio = {n: v[0] for n, v in cfg["almuerzos"].items()}
    base_costo = {n: v[1] for n, v in cfg["insumos"].items()}
    base_unidad = {n: v[0] for n, v in cfg["insumos"].items()}
    pesos_almuerzo = [v[3] for v in cfg["almuerzos"].values()]
    nombres_almuerzo = list(cfg["almuerzos"])
    consumo = {n: Decimal(0) for n in cfg["insumos"]}   # consumo total por insumo
    mermas = {n: Decimal(0) for n in cfg["insumos"]}
    cuentas = {"ventas": 0, "items": 0, "encargos_entregados": 0, "encargos_cancelados": 0,
               "fiados": 0, "pagos": 0, "mermas": 0}
    fiado_generado = Decimal(0)
    pagos_cronologicos = []   # (fecha_pago, venta_id, monto, medio, total_venta, dia_idx_fecha)
    cobros_dia = {}           # dia_idx -> {medio: monto}
    ventas_fiado_pendientes = []

    def costo_receta(nombre, dia_idx):
        return sum(Decimal(cant) * _costo(base_costo[ins], dia_idx) for ins, cant in receta[nombre].items())

    def consumir(origen_col, origen_id, cuentas_por_almuerzo, dia_idx, cuando):
        por_insumo = {}
        for nombre, cant in cuentas_por_almuerzo.items():
            for ins, qty in receta[nombre].items():
                por_insumo[ins] = por_insumo.get(ins, Decimal(0)) + Decimal(qty) * cant
        for ins, qty in por_insumo.items():
            q = _dec(qty)
            consumo[ins] += q
            conn.execute(
                f"""INSERT INTO consumos (local_id, {origen_col}, insumo_id, cantidad, costo_unitario, creado_en)
                    VALUES (%s, %s, %s, %s, %s, %s)""",
                (local_id, origen_id, insumo_id[ins], q, _costo(base_costo[ins], dia_idx), cuando))

    def insertar_items(venta_id, lineas, dia_idx):
        for nombre, cant, precio in lineas:
            conn.execute(
                """INSERT INTO venta_items (local_id, venta_id, almuerzo_id, cantidad, precio_unitario, costo_unitario)
                   VALUES (%s, %s, %s, %s, %s, %s)""",
                (local_id, venta_id, almuerzo_id[nombre], cant, precio, costo_receta(nombre, dia_idx)))
            cuentas["items"] += 1

    for dia_idx in range(dias):
        dia = inicio + timedelta(days=dia_idx)
        base = cfg["ventas_dia_semana"] if dia.weekday() < 5 else cfg["ventas_fin_semana"]
        cobros_dia.setdefault(dia_idx, {"efectivo": Decimal(0), "transferencia": Decimal(0), "tarjeta": Decimal(0)})

        for _ in range(max(3, round(rnd.gauss(base, base * 0.2)))):
            cuando = _hora(rnd, dia, zona)
            elegidos = []
            for _k in range(rnd.choice([1, 1, 1, 2, 2, 3])):
                candidato = rnd.choices(nombres_almuerzo, weights=pesos_almuerzo)[0]
                if candidato not in elegidos:
                    elegidos.append(candidato)
            lineas, total = [], Decimal(0)
            cantidades = {}
            for nombre in elegidos:
                cant = rnd.choice([1, 1, 1, 2])
                precio = _precio(base_precio[nombre], dia_idx)
                lineas.append((nombre, cant, precio))
                cantidades[nombre] = cant
                total += precio * cant
            medio = rnd.choices(["efectivo", "transferencia", "tarjeta", "fiado"], weights=cfg["pesos_medio"])[0]
            cliente = rnd.choice(NOMBRES) if (medio == "fiado" or rnd.random() < 0.3) else ""
            estado = "pendiente" if medio == "fiado" else "pagado"
            vendedor = dueno_id if rnd.random() < 0.2 else vendedor_id
            venta_id = conn.execute(
                """INSERT INTO ventas (local_id, client_uuid, vendedor_id, medio_pago, estado_pago,
                                       cliente_nombre, total, creado_en)
                   VALUES (%s, %s, %s, %s, %s, %s, %s, %s) RETURNING id""",
                (local_id, str(uuid.uuid4()), vendedor, medio, estado, cliente, total, cuando)).fetchone()[0]
            cuentas["ventas"] += 1
            insertar_items(venta_id, lineas, dia_idx)
            consumir("venta_id", venta_id, cantidades, dia_idx, cuando)
            if medio == "fiado":
                cuentas["fiados"] += 1
                fiado_generado += total
                ventas_fiado_pendientes.append((venta_id, total, dia_idx))
            else:
                cobros_dia[dia_idx][medio] += total

        # Encargos del día: se retiran entre 12:30 y 14:30; 80 % se entregan
        for _ in range(rnd.choice([0, 1, 1, 2])):
            creado = _hora(rnd, dia, zona, 9, 11)
            retiro = _hora(rnd, dia, zona, 12, 14)
            elegidos = rnd.sample(nombres_almuerzo, rnd.choice([1, 1, 2]))
            cantidades = {n: rnd.choice([1, 2, 3]) for n in elegidos}
            entregado = rnd.random() < 0.8
            enc_id = conn.execute(
                """INSERT INTO encargos (local_id, client_uuid, cliente_nombre, hora_retiro, modalidad,
                                         estado, creado_en)
                   VALUES (%s, %s, %s, %s, %s, %s, %s) RETURNING id""",
                (local_id, str(uuid.uuid4()), rnd.choice(NOMBRES), retiro,
                 rnd.choice(["servir", "llevar"]), "entregado" if entregado else "cancelado", creado)).fetchone()[0]
            if not entregado:
                cuentas["encargos_cancelados"] += 1
                continue
            cuentas["encargos_entregados"] += 1
            lineas = [(n, c, _precio(base_precio[n], dia_idx)) for n, c in cantidades.items()]
            total = sum(p * c for _, c, p in lineas)
            medio = rnd.choice(["efectivo", "transferencia", "tarjeta"])
            venta_id = conn.execute(
                """INSERT INTO ventas (local_id, client_uuid, vendedor_id, medio_pago, estado_pago,
                                       cliente_nombre, total, creado_en)
                   VALUES (%s, gen_random_uuid(), %s, %s, 'pagado', '', %s, %s) RETURNING id""",
                (local_id, vendedor_id, medio, total, retiro)).fetchone()[0]
            conn.execute("UPDATE encargos SET venta_id = %s WHERE local_id = %s AND id = %s",
                         (venta_id, local_id, enc_id))
            insertar_items(venta_id, lineas, dia_idx)
            consumir("encargo_id", enc_id, cantidades, dia_idx, creado)
            cobros_dia[dia_idx][medio] += total
            cuentas["ventas"] += 1

        # Mermas / sobrantes del día (25 % de los días)
        if rnd.random() < 0.25:
            ins = rnd.choice([n for n in cfg["insumos"] if cfg["insumos"][n][0] != "L"])
            qty = _dec(rnd.uniform(0.5, 2.0), 2) if cfg["insumos"][ins][0] != "unidad" else Decimal(rnd.randint(1, 3))
            mermas[ins] += qty
            conn.execute(
                """INSERT INTO movimientos (local_id, client_uuid, insumo_id, tipo, cantidad, costo_total, nota, creado_en)
                   VALUES (%s, %s, %s, 'merma', %s, %s, %s, %s)""",
                (local_id, str(uuid.uuid4()), insumo_id[ins], qty, qty * _costo(base_costo[ins], dia_idx),
                 "sobrante o deterioro del día", _hora(rnd, dia, zona, 15, 16)))
            cuentas["mermas"] += 1

    # Pagos de fiados: la mitad se paga en 2-20 días (a veces parcial); el resto queda pendiente
    saldo = {}
    for venta_id, total, dia_idx in ventas_fiado_pendientes:
        if rnd.random() < 0.5:
            pago_idx = dia_idx + rnd.randint(2, 20)
            if pago_idx >= dias:
                continue
            monto = total if rnd.random() < 0.7 else _dec(total / 2, 2)
            medio = rnd.choice(["efectivo", "transferencia"])
            pagos_cronologicos.append((pago_idx, venta_id, monto, medio, total, dia_idx))
    for pago_idx, venta_id, monto, medio, total, _ in sorted(pagos_cronologicos):
        dia = inicio + timedelta(days=pago_idx)
        conn.execute(
            """INSERT INTO pagos_fiado (local_id, client_uuid, venta_id, monto, medio_pago, creado_en)
               VALUES (%s, %s, %s, %s, %s, %s)""",
            (local_id, str(uuid.uuid4()), venta_id, monto, medio, _hora(rnd, dia, zona, 12, 19)))
        cobros_dia.setdefault(pago_idx, {"efectivo": Decimal(0), "transferencia": Decimal(0), "tarjeta": Decimal(0)})
        cobros_dia[pago_idx][medio] += monto
        saldo[venta_id] = saldo.get(venta_id, Decimal(0)) + monto
        cuentas["pagos"] += 1
    for venta_id, total, _ in ventas_fiado_pendientes:
        if saldo.get(venta_id, 0) >= total:
            conn.execute("UPDATE ventas SET estado_pago = 'pagado' WHERE local_id = %s AND id = %s", (local_id, venta_id))

    # Cierres de caja por día (cerrados), con el fiado pendiente al cierre de cada día
    fiado_pendiente_cum = Decimal(0)
    cobros_fiado_cum = Decimal(0)
    fiados_por_dia = {}
    for venta_id, total, dia_idx in ventas_fiado_pendientes:
        fiados_por_dia[dia_idx] = fiados_por_dia.get(dia_idx, Decimal(0)) + total
    pagos_por_dia = {}
    for pago_idx, _, monto, _, _, _ in pagos_cronologicos:
        pagos_por_dia[pago_idx] = pagos_por_dia.get(pago_idx, Decimal(0)) + monto
    for dia_idx in range(dias):
        dia = inicio + timedelta(days=dia_idx)
        fiado_pendiente_cum += fiados_por_dia.get(dia_idx, 0) - pagos_por_dia.get(dia_idx, 0)
        c = cobros_dia.get(dia_idx, {})
        conn.execute(
            """INSERT INTO cierres_caja (local_id, fecha, efectivo, transferencia, tarjeta, fiado_pendiente)
               VALUES (%s, %s, %s, %s, %s, %s)""",
            (local_id, dia, c.get("efectivo", 0), c.get("transferencia", 0), c.get("tarjeta", 0),
             fiado_pendiente_cum))

    # Hoy: menú fijado y dos encargos pendientes (reservas abiertas)
    porciones_hoy = {n: 30 for n in cfg["almuerzos"]}
    reservado = {n: 0 for n in cfg["almuerzos"]}
    for n in rnd.sample(nombres_almuerzo, 2):
        reservado[n] += 2
    hoy_creado = datetime.now(ZoneInfo(zona))
    for n, cant in reservado.items():
        if cant:
            enc = conn.execute(
                """INSERT INTO encargos (local_id, client_uuid, cliente_nombre, hora_retiro, modalidad, estado)
                   VALUES (%s, %s, %s, %s, 'llevar', 'pendiente') RETURNING id""",
                (local_id, str(uuid.uuid4()), rnd.choice(NOMBRES),
                 hoy_creado + timedelta(hours=2))).fetchone()[0]
            conn.execute(
                """INSERT INTO encargo_items (local_id, encargo_id, almuerzo_id, cantidad, precio_unitario, costo_unitario)
                   VALUES (%s, %s, %s, %s, %s, %s)""",
                (local_id, enc, almuerzo_id[n], cant, base_precio[n], costo_receta(n, dias)))
            consumir("encargo_id", enc, {n: cant}, dias, hoy_creado)
    for n in cfg["almuerzos"]:
        conn.execute("UPDATE almuerzos SET porciones_disponibles = %s WHERE local_id = %s AND id = %s",
                     (porciones_hoy[n] - reservado[n], local_id, almuerzo_id[n]))

    # Stock: entrada inicial calibrada = consumo + mermas + reserva final
    for nombre, (unidad, costo, minimo, reserva) in cfg["insumos"].items():
        total_salida = consumo[nombre] + mermas[nombre]
        entrada = total_salida + reserva
        conn.execute(
            """INSERT INTO movimientos (local_id, client_uuid, insumo_id, tipo, cantidad, costo_total, nota, creado_en)
               VALUES (%s, %s, %s, 'entrada', %s, %s, 'compra inicial del período', %s)""",
            (local_id, str(uuid.uuid4()), insumo_id[nombre], entrada, entrada * _costo(costo, 0),
             datetime(inicio.year, inicio.month, inicio.day, 7, 0, tzinfo=ZoneInfo(zona))))
        conn.execute("UPDATE insumos SET stock = %s WHERE local_id = %s AND id = %s",
                     (reserva, local_id, insumo_id[nombre]))

    return {"local_id": str(local_id), "nombre": cfg["nombre"], "zona": zona,
            "periodo": f"{inicio.isoformat()} a {hoy.isoformat()}", "cuentas": cuentas,
            "insumos": len(cfg["insumos"]), "almuerzos": len(cfg["almuerzos"])}


ENTORNOS_PROHIBIDOS = {"produccion", "production", "prod"}
HOSTS_LOCALES = {"localhost", "127.0.0.1", "::1", ""}


def verificar_entorno(url: str) -> None:
    """Guarda contra cargar datos demo en producción o en una base remota por error."""
    entorno = os.environ.get("ENTORNO", "desarrollo").lower()
    if entorno in ENTORNOS_PROHIBIDOS:
        raise RuntimeError(f"Seed bloqueado: ENTORNO={entorno}. Los datos demo nunca se cargan en producción.")
    host = psycopg.conninfo.conninfo_to_dict(url).get("host", "") or ""
    if host not in HOSTS_LOCALES and os.environ.get("SEED_PERMITIR_REMOTO") != "1":
        raise RuntimeError(f"Seed bloqueado: el host '{host}' no es local. "
                           "Para una base remota de desarrollo defina SEED_PERMITIR_REMOTO=1.")


def ejecutar(url: str, dias: int = 90, reset: bool = False, semilla: int = 42) -> list[dict]:
    verificar_entorno(url)
    migrar(url)
    rnd = random.Random(semilla)
    with psycopg.connect(url) as conn:
        existentes = conn.execute("SELECT count(*) FROM locales WHERE nombre = ANY(%s)",
                                  ([c["nombre"] for c in LOCALES],)).fetchone()[0]
        if existentes and not reset:
            raise RuntimeError("Ya existen locales demo. Use --reset para reemplazarlos (solo en desarrollo).")
        if reset:
            conn.execute("TRUNCATE locales, usuarios CASCADE")
        resumen = [_insertar_local(conn, cfg, dias, rnd) for cfg in LOCALES]
        conn.commit()
    return resumen


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description="Carga datos demo de la tienda")
    parser.add_argument("--dias", type=int, default=90)
    parser.add_argument("--reset", action="store_true", help="Borra locales y usuarios antes de cargar (NO producción)")
    args = parser.parse_args(argv)
    url = os.environ.get("DATABASE_URL")
    if not url:
        print("Falta DATABASE_URL", file=sys.stderr)
        return 1
    resumen = ejecutar(url, dias=args.dias, reset=args.reset)
    for r in resumen:
        print(f"{r['nombre']} [{r['zona']}] {r['periodo']}")
        print("   ", ", ".join(f"{k}={v}" for k, v in r["cuentas"].items()))
    print("Cuentas demo: dueno@elcruce.demo / dueno@losrobles.demo  (vendedor@...)  clave:", DEMO_PASSWORD)
    return 0


if __name__ == "__main__":
    sys.exit(main())
