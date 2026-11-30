#!/usr/bin/env python3
"""Servidor central de la tienda: SQLite + API JSON + eventos en tiempo real (SSE).

Uso:  python3 server.py      (escucha en 0.0.0.0:8000)
Sin dependencias: solo la libreria estandar de Python 3.
"""
import json
import math
import os
import re
import sqlite3
import threading
from contextlib import contextmanager
from datetime import date, datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse

BASE = os.path.dirname(os.path.abspath(__file__))
DB_PATH = os.path.join(BASE, "tienda.db")
PUERTO = 8000

bloqueo = threading.Lock()          # una escritura/lectura a la vez sobre SQLite
cambios = threading.Condition()     # avisa a los clientes conectados por SSE
version = 0                         # sube en cada cambio de datos

SCHEMA = """
CREATE TABLE IF NOT EXISTS insumos (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    nombre TEXT NOT NULL UNIQUE COLLATE NOCASE,
    categoria TEXT NOT NULL DEFAULT 'General',
    unidad TEXT NOT NULL DEFAULT 'unidad',
    stock REAL NOT NULL DEFAULT 0 CHECK (stock >= 0),
    stock_minimo REAL NOT NULL DEFAULT 0 CHECK (stock_minimo >= 0),
    costo REAL NOT NULL DEFAULT 0 CHECK (costo >= 0),
    precio REAL NOT NULL DEFAULT 0 CHECK (precio >= 0)
);
CREATE TABLE IF NOT EXISTS almuerzos (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    nombre TEXT NOT NULL,
    descripcion TEXT NOT NULL DEFAULT '',
    precio REAL NOT NULL CHECK (precio >= 0),
    activo INTEGER NOT NULL DEFAULT 1
);
CREATE TABLE IF NOT EXISTS receta (
    almuerzo_id INTEGER NOT NULL REFERENCES almuerzos(id) ON DELETE CASCADE,
    insumo_id INTEGER NOT NULL REFERENCES insumos(id),
    cantidad REAL NOT NULL CHECK (cantidad > 0),
    PRIMARY KEY (almuerzo_id, insumo_id)
);
CREATE TABLE IF NOT EXISTS pedidos (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    cliente TEXT NOT NULL,
    almuerzo_id INTEGER NOT NULL REFERENCES almuerzos(id),
    almuerzo_nombre TEXT NOT NULL,
    cantidad INTEGER NOT NULL CHECK (cantidad > 0),
    precio_unit REAL NOT NULL,
    costo_unit REAL NOT NULL,
    total REAL NOT NULL,
    ganancia REAL NOT NULL,
    fecha TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS consumos (
    pedido_id INTEGER NOT NULL REFERENCES pedidos(id) ON DELETE CASCADE,
    insumo_id INTEGER NOT NULL REFERENCES insumos(id),
    cantidad REAL NOT NULL
);
CREATE TABLE IF NOT EXISTS movimientos (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    insumo_id INTEGER NOT NULL REFERENCES insumos(id),
    tipo TEXT NOT NULL CHECK (tipo IN ('entrada', 'salida', 'merma', 'vencido')),
    cantidad REAL NOT NULL CHECK (cantidad > 0),
    vencimiento TEXT,
    observacion TEXT NOT NULL DEFAULT '',
    fecha TEXT NOT NULL
);
"""


class ErrorApi(Exception):
    def __init__(self, mensaje, status=400):
        super().__init__(mensaje)
        self.status = status


def ahora():
    return datetime.now().strftime("%Y-%m-%d %H:%M")


@contextmanager
def db():
    """Conexion exclusiva: confirma si todo sale bien y deshace si hay error."""
    with bloqueo:
        con = sqlite3.connect(DB_PATH)
        con.row_factory = sqlite3.Row
        con.execute("PRAGMA foreign_keys = ON")
        try:
            yield con
            con.commit()
        except Exception:
            con.rollback()
            raise
        finally:
            con.close()


def notificar():
    """Avisa a todas las pantallas conectadas que los datos cambiaron."""
    global version
    with cambios:
        version += 1
        cambios.notify_all()


# ---------- Validaciones ----------

def leer_texto(d, campo, etiqueta, maximo=60, obligatorio=True):
    valor = str(d.get(campo) or "").strip()
    if obligatorio and not valor:
        raise ErrorApi(f"Falta completar {etiqueta}.")
    if len(valor) > maximo:
        raise ErrorApi(f"{etiqueta[0].upper() + etiqueta[1:]} no puede tener más de {maximo} letras.")
    return valor


def leer_num(d, campo, etiqueta, minimo=0.0, positivo=False):
    try:
        n = float(d.get(campo))
    except (TypeError, ValueError):
        raise ErrorApi(f"Revise {etiqueta}: escriba un número, por ejemplo 12 o 3.5.")
    if math.isnan(n) or math.isinf(n):
        raise ErrorApi(f"Revise {etiqueta}: el número no es válido.")
    if positivo and n <= 0:
        raise ErrorApi(f"{etiqueta[0].upper() + etiqueta[1:]} debe ser mayor que cero.")
    if n < minimo:
        raise ErrorApi(f"{etiqueta[0].upper() + etiqueta[1:]} no puede ser negativo.")
    return n


def leer_entero(d, campo, etiqueta):
    n = leer_num(d, campo, etiqueta, positivo=True)
    if n != int(n):
        raise ErrorApi(f"{etiqueta[0].upper() + etiqueta[1:]} debe ser un número entero.")
    return int(n)


def fila(con, tabla, iid, nombre_entidad):
    r = con.execute(f"SELECT * FROM {tabla} WHERE id = ?", (iid,)).fetchone()
    if r is None:
        raise ErrorApi(f"Ese {nombre_entidad} no existe.", 404)
    return r


def guardar(con, tabla, datos, iid=None):
    """Inserta o actualiza. Las columnas vienen del codigo, nunca del usuario."""
    if iid is None:
        cur = con.execute(
            f"INSERT INTO {tabla} ({', '.join(datos)}) VALUES ({', '.join('?' * len(datos))})",
            list(datos.values()),
        )
        return cur.lastrowid
    sets = ", ".join(f"{c} = ?" for c in datos)
    con.execute(f"UPDATE {tabla} SET {sets} WHERE id = ?", [*datos.values(), iid])
    return iid


def ajustar_stock(con, insumo_id, delta):
    """Suma o resta stock. Nunca deja el stock en negativo."""
    r = fila(con, "insumos", insumo_id, "insumo")
    nuevo = r["stock"] + delta
    if nuevo < -1e-9:
        raise ErrorApi(
            f"No hay suficiente {r['nombre']}. Quedan {r['stock']:g} {r['unidad']}.", 409
        )
    con.execute("UPDATE insumos SET stock = ? WHERE id = ?", (max(nuevo, 0.0), insumo_id))


# ---------- Insumos (CRUD) ----------

def leer_insumo(d):
    return {
        "nombre": leer_texto(d, "nombre", "el nombre del producto"),
        "categoria": leer_texto(d, "categoria", "la categoría", 30, obligatorio=False) or "General",
        "unidad": leer_texto(d, "unidad", "la unidad", 20, obligatorio=False) or "unidad",
        "stock": leer_num(d, "stock", "la cantidad actual"),
        "stock_minimo": leer_num(d, "stock_minimo", "el stock mínimo"),
        "costo": leer_num(d, "costo", "el costo de compra"),
        "precio": leer_num(d, "precio", "el precio de venta"),
    }


def listar_insumos(_d=None, _i=None):
    with db() as con:
        return [dict(r) for r in con.execute("SELECT * FROM insumos ORDER BY categoria, nombre")]


def crear_insumo(d, _i=None):
    datos = leer_insumo(d)
    with db() as con:
        return dict(fila(con, "insumos", guardar(con, "insumos", datos), "insumo"))


def actualizar_insumo(d, iid):
    datos = leer_insumo(d)
    with db() as con:
        fila(con, "insumos", iid, "insumo")
        guardar(con, "insumos", datos, iid)
        return dict(fila(con, "insumos", iid, "insumo"))


def eliminar_insumo(_d, iid):
    with db() as con:
        fila(con, "insumos", iid, "insumo")
        usos = {
            "un almuerzo": "SELECT COUNT(*) FROM receta WHERE insumo_id = ?",
            "un pedido": "SELECT COUNT(*) FROM consumos WHERE insumo_id = ?",
            "movimientos de alimentos": "SELECT COUNT(*) FROM movimientos WHERE insumo_id = ?",
        }
        for nombre, sql in usos.items():
            if con.execute(sql, (iid,)).fetchone()[0]:
                raise ErrorApi(f"Este insumo está en {nombre}. Quítelo de allí antes de borrarlo.", 409)
        con.execute("DELETE FROM insumos WHERE id = ?", (iid,))
    return {"ok": True}


# ---------- Almuerzos (receta, costo, ganancia) ----------

def almuerzo_completo(con, aid):
    a = fila(con, "almuerzos", aid, "almuerzo")
    receta = [dict(r) for r in con.execute(
        "SELECT r.insumo_id, r.cantidad, i.nombre, i.unidad, i.costo, i.stock "
        "FROM receta r JOIN insumos i ON i.id = r.insumo_id WHERE r.almuerzo_id = ? ORDER BY i.nombre",
        (aid,),
    )]
    costo = sum(x["cantidad"] * x["costo"] for x in receta)
    precio = a["precio"]
    ganancia = precio - costo
    usado = con.execute("SELECT COUNT(*) FROM pedidos WHERE almuerzo_id = ?", (aid,)).fetchone()[0] > 0
    return {
        "id": a["id"],
        "nombre": a["nombre"],
        "descripcion": a["descripcion"],
        "precio": precio,
        "activo": bool(a["activo"]),
        "receta": receta,
        "costo": round(costo, 2),
        "ganancia": round(ganancia, 2),
        "margen": round(ganancia / precio * 100, 1) if precio else 0.0,
        "disponibles": min((int(x["stock"] // x["cantidad"]) for x in receta), default=0),
        "usado": usado,
    }


def leer_receta(d):
    items = d.get("receta")
    if not isinstance(items, list) or not items:
        raise ErrorApi("El almuerzo necesita al menos un ingrediente.")
    receta = {}
    for item in items:
        if not isinstance(item, dict):
            raise ErrorApi("La receta no tiene el formato correcto.")
        try:
            iid = int(item.get("insumo_id"))
        except (TypeError, ValueError):
            raise ErrorApi("Elija un insumo para cada ingrediente.")
        cantidad = leer_num(item, "cantidad", "la cantidad de cada ingrediente", positivo=True)
        receta[iid] = receta.get(iid, 0) + cantidad  # un insumo no se repite en la receta
    return receta


def guardar_receta(con, aid, receta):
    con.execute("DELETE FROM receta WHERE almuerzo_id = ?", (aid,))
    for iid, cantidad in receta.items():
        fila(con, "insumos", iid, "insumo")
        con.execute("INSERT INTO receta (almuerzo_id, insumo_id, cantidad) VALUES (?,?,?)", (aid, iid, cantidad))


def leer_almuerzo(d):
    return {
        "nombre": leer_texto(d, "nombre", "el nombre del almuerzo"),
        "descripcion": leer_texto(d, "descripcion", "la descripción", 200, obligatorio=False),
        "precio": leer_num(d, "precio", "el precio de venta"),
    }


def listar_almuerzos(_d=None, _i=None):
    with db() as con:
        ids = [r["id"] for r in con.execute("SELECT id FROM almuerzos ORDER BY activo DESC, nombre")]
        return [almuerzo_completo(con, i) for i in ids]


def crear_almuerzo(d, _i=None):
    datos, receta = leer_almuerzo(d), leer_receta(d)
    with db() as con:
        aid = guardar(con, "almuerzos", {**datos, "activo": 1})
        guardar_receta(con, aid, receta)
        return almuerzo_completo(con, aid)


def actualizar_almuerzo(d, aid):
    datos, receta = leer_almuerzo(d), leer_receta(d)
    with db() as con:
        fila(con, "almuerzos", aid, "almuerzo")
        guardar(con, "almuerzos", datos, aid)
        guardar_receta(con, aid, receta)
        return almuerzo_completo(con, aid)


def eliminar_almuerzo(_d, aid):
    with db() as con:
        a = almuerzo_completo(con, aid)
        if a["usado"]:
            # Ya tiene ventas: no se borra para no perder el historial, solo se oculta.
            con.execute("UPDATE almuerzos SET activo = 0 WHERE id = ?", (aid,))
            return {"ok": True, "desactivado": True}
        con.execute("DELETE FROM almuerzos WHERE id = ?", (aid,))
    return {"ok": True, "desactivado": False}


# ---------- Pedidos (ventas) ----------

def crear_pedido(d, _i=None):
    cliente = leer_texto(d, "cliente", "el nombre del cliente")
    cantidad = leer_entero(d, "cantidad", "la cantidad de almuerzos")
    try:
        aid = int(d.get("almuerzo_id"))
    except (TypeError, ValueError):
        raise ErrorApi("Elija un almuerzo.")
    with db() as con:
        a = fila(con, "almuerzos", aid, "almuerzo")
        if not a["activo"]:
            raise ErrorApi("Ese almuerzo está desactivado y no se puede vender.", 409)
        receta = [dict(r) for r in con.execute(
            "SELECT r.insumo_id, r.cantidad, i.nombre, i.unidad, i.costo, i.stock "
            "FROM receta r JOIN insumos i ON i.id = r.insumo_id WHERE r.almuerzo_id = ?", (aid,))]
        if not receta:
            raise ErrorApi("Ese almuerzo no tiene ingredientes; revise su receta.", 409)
        for x in receta:  # revisar todo antes de descontar nada
            necesario = x["cantidad"] * cantidad
            if necesario > x["stock"] + 1e-9:
                raise ErrorApi(
                    f"No alcanza {x['nombre']} para {cantidad} almuerzo(s). "
                    f"Quedan {x['stock']:g} {x['unidad']}.", 409)
        costo_unit = sum(x["cantidad"] * x["costo"] for x in receta)
        total = a["precio"] * cantidad
        ganancia = total - costo_unit * cantidad
        pid = guardar(con, "pedidos", {
            "cliente": cliente, "almuerzo_id": aid, "almuerzo_nombre": a["nombre"],
            "cantidad": cantidad, "precio_unit": a["precio"], "costo_unit": round(costo_unit, 2),
            "total": round(total, 2), "ganancia": round(ganancia, 2), "fecha": ahora(),
        })
        for x in receta:
            gasto = x["cantidad"] * cantidad
            ajustar_stock(con, x["insumo_id"], -gasto)
            con.execute("INSERT INTO consumos (pedido_id, insumo_id, cantidad) VALUES (?,?,?)",
                        (pid, x["insumo_id"], gasto))
        return dict(fila(con, "pedidos", pid, "pedido"))


def listar_pedidos(_d=None, _i=None):
    with db() as con:
        return [dict(r) for r in con.execute("SELECT * FROM pedidos ORDER BY id DESC LIMIT 300")]


def cancelar_pedido(_d, pid):
    with db() as con:
        fila(con, "pedidos", pid, "pedido")
        for c in con.execute("SELECT insumo_id, cantidad FROM consumos WHERE pedido_id = ?", (pid,)).fetchall():
            con.execute("UPDATE insumos SET stock = stock + ? WHERE id = ?", (c["cantidad"], c["insumo_id"]))
        con.execute("DELETE FROM pedidos WHERE id = ?", (pid,))  # consumos se borran en cascada
    return {"ok": True}


# ---------- Alimentos (movimientos con fecha y hora) ----------

SIGNO = {"entrada": 1, "salida": -1, "merma": -1, "vencido": -1}


def leer_movimiento(d):
    try:
        iid = int(d.get("insumo_id"))
    except (TypeError, ValueError):
        raise ErrorApi("Elija el producto del movimiento.")
    tipo = str(d.get("tipo") or "")
    if tipo not in SIGNO:
        raise ErrorApi("Elija el tipo: entrada, salida, merma o vencido.")
    venc = str(d.get("vencimiento") or "").strip() or None
    if venc:
        try:
            datetime.strptime(venc, "%Y-%m-%d")
        except ValueError:
            raise ErrorApi("La fecha de vencimiento debe tener el formato AAAA-MM-DD.")
    return {
        "insumo_id": iid,
        "tipo": tipo,
        "cantidad": leer_num(d, "cantidad", "la cantidad", positivo=True),
        "vencimiento": venc,
        "observacion": leer_texto(d, "observacion", "la observación", 200, obligatorio=False),
    }


def listar_movimientos(_d=None, _i=None):
    with db() as con:
        return [dict(r) for r in con.execute(
            "SELECT m.*, i.nombre AS insumo, i.unidad FROM movimientos m "
            "JOIN insumos i ON i.id = m.insumo_id ORDER BY m.id DESC LIMIT 300")]


def crear_movimiento(d, _i=None):
    datos = leer_movimiento(d)
    with db() as con:
        ajustar_stock(con, datos["insumo_id"], SIGNO[datos["tipo"]] * datos["cantidad"])
        datos["fecha"] = ahora()
        mid = guardar(con, "movimientos", datos)
        return dict(con.execute("SELECT m.*, i.nombre AS insumo, i.unidad FROM movimientos m "
                                "JOIN insumos i ON i.id = m.insumo_id WHERE m.id = ?", (mid,)).fetchone())


def actualizar_movimiento(d, mid):
    datos = leer_movimiento(d)
    with db() as con:
        viejo = fila(con, "movimientos", mid, "movimiento")
        ajustar_stock(con, viejo["insumo_id"], -SIGNO[viejo["tipo"]] * viejo["cantidad"])  # deshace
        ajustar_stock(con, datos["insumo_id"], SIGNO[datos["tipo"]] * datos["cantidad"])   # aplica
        guardar(con, "movimientos", datos, mid)
        return dict(con.execute("SELECT m.*, i.nombre AS insumo, i.unidad FROM movimientos m "
                                "JOIN insumos i ON i.id = m.insumo_id WHERE m.id = ?", (mid,)).fetchone())


def eliminar_movimiento(_d, mid):
    with db() as con:
        viejo = fila(con, "movimientos", mid, "movimiento")
        ajustar_stock(con, viejo["insumo_id"], -SIGNO[viejo["tipo"]] * viejo["cantidad"])
        con.execute("DELETE FROM movimientos WHERE id = ?", (mid,))
    return {"ok": True}


# ---------- Resumen financiero ----------

def resumen(_d=None, _i=None):
    hoy = date.today().isoformat()
    sql = ("SELECT COUNT(*) AS ventas, COALESCE(SUM(total), 0) AS ingresos, "
           "COALESCE(SUM(total - ganancia), 0) AS costos, COALESCE(SUM(ganancia), 0) AS ganancia FROM pedidos")

    def bloque(r):
        margen = round(r["ganancia"] / r["ingresos"] * 100, 1) if r["ingresos"] else 0.0
        return {"ventas": r["ventas"], "ingresos": round(r["ingresos"], 2), "costos": round(r["costos"], 2),
                "ganancia": round(r["ganancia"], 2), "margen": margen}

    with db() as con:
        hoy_r = con.execute(sql + " WHERE fecha LIKE ?", (hoy + "%",)).fetchone()
        total_r = con.execute(sql).fetchone()
        bajos = con.execute("SELECT COUNT(*) FROM insumos WHERE stock <= stock_minimo").fetchone()[0]
        por_vencer = con.execute(
            "SELECT COUNT(*) FROM movimientos WHERE tipo = 'entrada' AND vencimiento IS NOT NULL "
            "AND vencimiento <= date('now', '+3 day') AND vencimiento >= date('now')").fetchone()[0]
    return {"hoy": bloque(hoy_r), "total": bloque(total_r),
            "insumos_bajos": bajos, "por_vencer": por_vencer}


# ---------- Rutas ----------

RUTAS = {
    ("insumos", "GET", False): listar_insumos,
    ("insumos", "POST", False): crear_insumo,
    ("insumos", "PUT", True): actualizar_insumo,
    ("insumos", "DELETE", True): eliminar_insumo,
    ("almuerzos", "GET", False): listar_almuerzos,
    ("almuerzos", "POST", False): crear_almuerzo,
    ("almuerzos", "PUT", True): actualizar_almuerzo,
    ("almuerzos", "DELETE", True): eliminar_almuerzo,
    ("pedidos", "GET", False): listar_pedidos,
    ("pedidos", "POST", False): crear_pedido,
    ("pedidos", "DELETE", True): cancelar_pedido,
    ("alimentos", "GET", False): listar_movimientos,
    ("alimentos", "POST", False): crear_movimiento,
    ("alimentos", "PUT", True): actualizar_movimiento,
    ("alimentos", "DELETE", True): eliminar_movimiento,
}


def preparar_base():
    with db() as con:
        con.executescript(SCHEMA)
        if con.execute("SELECT COUNT(*) FROM insumos").fetchone()[0] == 0:
            insumos = [
                ("Pollo", "Carnes", "kilo", 10, 2, 4000, 0),
                ("Arroz", "Abarrotes", "kilo", 20, 5, 1000, 0),
                ("Ensalada", "Verduras", "kilo", 5, 1, 1500, 0),
                ("Pan", "Panadería", "unidad", 50, 10, 150, 250),
                ("Bebida 1.5 L", "Bebidas", "botella", 24, 6, 700, 1200),
                ("Papas", "Verduras", "kilo", 10, 2, 800, 0),
                ("Aceite", "Abarrotes", "litro", 6, 2, 2000, 0),
            ]
            con.executemany(
                "INSERT INTO insumos (nombre, categoria, unidad, stock, stock_minimo, costo, precio) "
                "VALUES (?,?,?,?,?,?,?)", insumos)
            aid = guardar(con, "almuerzos", {"nombre": "Almuerzo casero", "descripcion": "Pollo, arroz y ensalada",
                                             "precio": 3500, "activo": 1})
            ids = {r["nombre"]: r["id"] for r in con.execute("SELECT id, nombre FROM insumos")}
            guardar_receta(con, aid, {ids["Pollo"]: 0.25, ids["Arroz"]: 0.15, ids["Ensalada"]: 0.1,
                                      ids["Pan"]: 1, ids["Bebida 1.5 L"]: 1})


class Handler(BaseHTTPRequestHandler):
    server_version = "TiendaAPI/2.0"

    def do_GET(self):
        if urlparse(self.path).path == "/api/eventos":
            return self.transmitir_eventos()
        self.manejar("GET")

    def do_POST(self):
        self.manejar("POST")

    def do_PUT(self):
        self.manejar("PUT")

    def do_DELETE(self):
        self.manejar("DELETE")

    def leer_json(self):
        largo = int(self.headers.get("Content-Length") or 0)
        if largo == 0:
            return {}
        try:
            datos = json.loads(self.rfile.read(largo).decode("utf-8"))
        except ValueError:
            raise ErrorApi("Los datos no llegaron bien. Intente de nuevo.")
        if not isinstance(datos, dict):
            raise ErrorApi("Los datos no llegaron bien. Intente de nuevo.")
        return datos

    def enviar(self, status, obj):
        cuerpo = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(cuerpo)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(cuerpo)

    def manejar(self, metodo):
        ruta = urlparse(self.path).path
        try:
            if ruta == "/api/resumen" and metodo == "GET":
                return self.enviar(200, resumen())
            m = re.fullmatch(r"/api/(insumos|almuerzos|pedidos|alimentos)(?:/(\d+))?", ruta)
            if not m:
                raise ErrorApi("Esa dirección no existe.", 404)
            recurso, iid = m.group(1), (int(m.group(2)) if m.group(2) else None)
            operacion = RUTAS.get((recurso, metodo, iid is not None))
            if operacion is None:
                raise ErrorApi("Operación no permitida.", 405)
            datos = self.leer_json() if metodo in ("POST", "PUT") else {}
            resp = operacion(datos, iid)
            if metodo != "GET":
                notificar()
            self.enviar(201 if metodo == "POST" else 200, resp)
        except ErrorApi as e:
            self.enviar(e.status, {"error": str(e)})
        except sqlite3.IntegrityError:
            self.enviar(409, {"error": "Ese dato ya existe o está ligado a otro registro."})
        except Exception:
            self.enviar(500, {"error": "Error interno del servidor. Avise a quien instaló el sistema."})

    def transmitir_eventos(self):
        """Server-Sent Events: manda 'data: <version>' cada vez que algo cambia."""
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Cache-Control", "no-cache")
        self.end_headers()
        visto = -1
        try:
            while True:
                with cambios:
                    cambios.wait_for(lambda: version != visto, timeout=15)
                    actual = version
                if actual != visto:
                    visto = actual
                    self.wfile.write(f"data: {actual}\n\n".encode())
                else:
                    self.wfile.write(b": ping\n\n")  # mantiene viva la conexion
                self.wfile.flush()
        except (BrokenPipeError, ConnectionResetError):
            pass  # el cliente se desconecto

    def log_message(self, formato, *args):
        pass  # menos ruido en la consola


if __name__ == "__main__":
    preparar_base()
    servidor = ThreadingHTTPServer(("0.0.0.0", PUERTO), Handler)
    print(f"Tienda lista en http://localhost:{PUERTO}  (base de datos: {DB_PATH})")
    servidor.serve_forever()
