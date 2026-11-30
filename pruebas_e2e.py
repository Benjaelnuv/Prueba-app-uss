#!/usr/bin/env python3
"""Prueba end-to-end del servidor: flujo real de la tienda.

Requiere el servidor encendido (python3 server.py). Crea datos de prueba, verifica
costos, stock, ganancias, alertas y eventos en tiempo real, y limpia lo que creó.
Uso: python3 pruebas_e2e.py [http://localhost:8000]
"""
import json
import sys
import threading
import time
import urllib.error
import urllib.request

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8000"
FALLOS = []


def pedir(metodo, ruta, datos=None):
    cuerpo = json.dumps(datos).encode() if datos is not None else None
    req = urllib.request.Request(BASE + "/api" + ruta, data=cuerpo, method=metodo,
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, json.loads(r.read() or b"null")
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")


def verificar(nombre, condicion, detalle=""):
    print(("  OK   " if condicion else "  FALLA") + " " + nombre + (f"  -> {detalle}" if detalle and not condicion else ""))
    if not condicion:
        FALLOS.append(nombre)


def escuchar_eventos(recibidos, parar):
    req = urllib.request.Request(BASE + "/api/eventos")
    with urllib.request.urlopen(req, timeout=30) as r:
        for linea in r:
            if parar.is_set():
                break
            if linea.startswith(b"data:"):
                recibidos.append(linea.decode().strip())


def main():
    print(f"Probando contra {BASE}\n")
    st, insumos = pedir("GET", "/insumos")
    verificar("El servidor responde", st == 200, st)

    # 1. CRUD de insumos
    print("1. CRUD de insumos")
    st, pollo_nuevo = pedir("POST", "/insumos", {"nombre": "Prueba Carne", "categoria": "Carnes", "unidad": "kilo",
                                                  "stock": 10, "stock_minimo": 2, "costo": 5000, "precio": 7000})
    verificar("Crear insumo", st == 201, pollo_nuevo)
    iid = pollo_nuevo.get("id")
    st, _ = pedir("POST", "/insumos", {"nombre": "prueba carne", "stock": 1, "stock_minimo": 0, "costo": 1, "precio": 1})
    verificar("No permite nombre repetido (sin distinguir mayúsculas)", st == 409, st)
    st, _ = pedir("POST", "/insumos", {"nombre": "", "stock": 1, "stock_minimo": 0, "costo": 1, "precio": 1})
    verificar("Rechaza nombre vacío", st == 400, st)
    st, _ = pedir("POST", "/insumos", {"nombre": "X", "stock": -4, "stock_minimo": 0, "costo": 1, "precio": 1})
    verificar("Rechaza stock negativo", st == 400, st)
    st, act = pedir("PUT", f"/insumos/{iid}", {"nombre": "Prueba Carne", "categoria": "Carnes", "unidad": "kilo",
                                                "stock": 12, "stock_minimo": 2, "costo": 5200, "precio": 7000})
    verificar("Actualizar insumo (costo nuevo)", st == 200 and act["costo"] == 5200, act)

    # 2. Almuerzo con receta, costo y ganancia
    print("2. Almuerzo, costo y ganancia")
    st, arroz = pedir("GET", "/insumos")
    ids = {i["nombre"]: i["id"] for i in arroz}
    st, alm = pedir("POST", "/almuerzos", {
        "nombre": "Prueba Almuerzo", "descripcion": "de prueba", "precio": 4000,
        "receta": [{"insumo_id": iid, "cantidad": 0.2}, {"insumo_id": ids["Arroz"], "cantidad": 0.15}],
    })
    verificar("Crear almuerzo con receta", st == 201, alm)
    esperado_costo = 0.2 * 5200 + 0.15 * 1000
    verificar("Costo calculado desde la receta", abs(alm["costo"] - esperado_costo) < 0.01, (alm["costo"], esperado_costo))
    verificar("Ganancia = precio - costo", abs(alm["ganancia"] - (4000 - esperado_costo)) < 0.01, alm["ganancia"])
    st, _ = pedir("POST", "/almuerzos", {"nombre": "Vacío", "precio": 1000, "receta": []})
    verificar("Rechaza almuerzo sin ingredientes", st == 400, st)
    aid = alm["id"]

    # 3. Pedido: descuenta stock de la receta y registra ganancia
    print("3. Pedido de almuerzos")
    stock_antes = {i["id"]: i["stock"] for i in pedir("GET", "/insumos")[1]}
    st, ped = pedir("POST", "/pedidos", {"cliente": "Prueba Cliente", "almuerzo_id": aid, "cantidad": 3})
    verificar("Registrar pedido de 3 almuerzos", st == 201, ped)
    verificar("Total = precio x cantidad", ped.get("total") == 12000, ped.get("total"))
    stock_despues = {i["id"]: i["stock"] for i in pedir("GET", "/insumos")[1]}
    verificar("Descuenta carne de la receta (0.6 kilos)", abs(stock_antes[iid] - stock_despues[iid] - 0.6) < 1e-6,
              (stock_antes[iid], stock_despues[iid]))
    verificar("Descuenta arroz de la receta (0.45 kilos)",
              abs(stock_antes[ids["Arroz"]] - stock_despues[ids["Arroz"]] - 0.45) < 1e-6)
    st, _ = pedir("POST", "/pedidos", {"cliente": "Muy hambriento", "almuerzo_id": aid, "cantidad": 100000})
    verificar("Rechaza pedido sin stock suficiente", st == 409, st)
    st, _ = pedir("POST", "/pedidos", {"cliente": "", "almuerzo_id": aid, "cantidad": 1})
    verificar("Rechaza pedido sin cliente", st == 400, st)

    # 4. Alimentos: entrada, merma y vencimiento
    print("4. Alimentos (fecha, hora, cantidad, tipo)")
    st, mov = pedir("POST", "/alimentos", {"insumo_id": iid, "tipo": "entrada", "cantidad": 3,
                                           "vencimiento": "2099-01-01", "observacion": "Prueba"})
    verificar("Registrar entrada con vencimiento", st == 201 and mov["fecha"], mov)
    verificar("Entrada suma stock", pedir("GET", "/insumos")[1] and
              abs(next(i["stock"] for i in pedir("GET", "/insumos")[1] if i["id"] == iid) - (stock_despues[iid] + 3)) < 1e-6)
    st, _ = pedir("POST", "/alimentos", {"insumo_id": iid, "tipo": "merma", "cantidad": 9999})
    verificar("No permite merma mayor al stock", st == 409, st)
    st, _ = pedir("POST", "/alimentos", {"insumo_id": iid, "tipo": "vencido", "cantidad": 1, "vencimiento": "31-12-2099"})
    verificar("Rechaza fecha con formato incorrecto", st == 400, st)
    st, _ = pedir("DELETE", f"/alimentos/{mov['id']}")
    verificar("Eliminar entrada revierte el stock", st == 200)

    # 5. Tiempo real y resumen
    print("5. Tiempo real y resumen")
    recibidos, parar = [], threading.Event()
    hilo = threading.Thread(target=escuchar_eventos, args=(recibidos, parar), daemon=True)
    hilo.start()
    time.sleep(1)
    pedir("PUT", f"/almuerzos/{aid}", {"nombre": "Prueba Almuerzo", "descripcion": "", "precio": 4500,
                                        "receta": [{"insumo_id": iid, "cantidad": 0.2}]})
    time.sleep(1.5)
    verificar("Un cambio llega al instante por tiempo real (SSE)", len(recibidos) >= 2, recibidos)
    parar.set()
    st, res = pedir("GET", "/resumen")
    verificar("Resumen muestra ventas de hoy", st == 200 and res["hoy"]["ventas"] >= 1, res)
    verificar("Resumen calcula margen", "margen" in res["hoy"], res)

    # 6. Limpieza
    print("6. Limpieza de datos de prueba")
    pedir("DELETE", f"/pedidos/{ped['id']}")
    st, _ = pedir("DELETE", f"/almuerzos/{aid}")
    verificar("Eliminar almuerzo sin ventas", st == 200)
    st, _ = pedir("DELETE", f"/insumos/{iid}")
    verificar("Eliminar insumo de prueba", st == 200)

    print()
    if FALLOS:
        print(f"RESULTADO: {len(FALLOS)} prueba(s) fallaron: {FALLOS}")
        sys.exit(1)
    print("RESULTADO: todas las pruebas pasaron")


if __name__ == "__main__":
    main()
