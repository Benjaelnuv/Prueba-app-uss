from tests.ayudas import auth
from tests.fabrica import crear_almuerzo, crear_insumo, fijar_receta, vender


def test_menu_del_dia_fija_cupos_y_texto_whatsapp(client, escenario):
    t = escenario["tokens"]
    sopa = crear_almuerzo(client, t["a_dueno"], "Sopa de verduras", 3500, 0)
    pollo = crear_almuerzo(client, t["a_dueno"], "Pollo asado", 4500, 0)
    r = client.put("/api/menu-del-dia", headers=auth(t["a_dueno"]),
                   json={"porciones": [{"almuerzo_id": sopa, "porciones": 12}, {"almuerzo_id": pollo, "porciones": 8}]})
    assert r.status_code == 200 and r.json()["almuerzos_en_menu"] == 2

    menu = client.get("/api/menu-del-dia", headers=auth(t["a_vendedor"])).json()
    assert {m["nombre"]: m["porciones_disponibles"] for m in menu} == {"Pollo asado": 8, "Sopa de verduras": 12}

    texto = client.get("/api/menu-del-dia/whatsapp", headers=auth(t["a_vendedor"]))
    assert texto.status_code == 200
    assert "MENÚ DEL DÍA" in texto.text
    assert "$4.500" in texto.text and "quedan 8 porciones" in texto.text
    assert "Restaurant" not in texto.text  # no mezcla datos de otro local


def test_menu_no_listado_queda_sin_cupo(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Del ayer", 3000, 0)
    client.put("/api/menu-del-dia", headers=auth(t["a_dueno"]),
               json={"porciones": [{"almuerzo_id": plato, "porciones": 5}]})
    assert vender(client, t["a_vendedor"], plato).status_code == 201  # 5 -> 4
    # Al fijar el menú de otro día, este plato deja de tener cupo
    otro = crear_almuerzo(client, t["a_dueno"], "Hoy", 3000, 0)
    client.put("/api/menu-del-dia", headers=auth(t["a_dueno"]),
               json={"porciones": [{"almuerzo_id": otro, "porciones": 4}]})
    assert vender(client, t["a_vendedor"], plato).status_code == 409


def test_vendedor_no_fija_menu_ni_recetas(client, escenario):
    t = escenario["tokens"]
    plato = crear_almuerzo(client, t["a_dueno"], "Lasaña", 5000, 5)
    assert client.put("/api/menu-del-dia", headers=auth(t["a_vendedor"]),
                      json={"porciones": [{"almuerzo_id": plato, "porciones": 9}]}).status_code == 403
    assert client.put(f"/api/almuerzos/{plato}/receta", headers=auth(t["a_vendedor"]),
                      json={"ingredientes": []}).status_code == 403


def test_costo_beneficio_por_almuerzo(client, escenario):
    t = escenario["tokens"]
    fideos = crear_insumo(client, t["a_dueno"], "Fideos", 50, 300)
    salsa = crear_insumo(client, t["a_dueno"], "Salsa", 50, 200)
    lasana = crear_almuerzo(client, t["a_dueno"], "Fideos con salsa", 4000, 10)
    fijar_receta(client, t["a_dueno"], lasana, [(fideos, 0.5), (salsa, 0.25)])  # 150 + 50 = 200

    costos = client.get("/api/almuerzos/costos", headers=auth(t["a_dueno"])).json()
    fila = next(c for c in costos if c["id"] == lasana)
    assert fila["costo_porcion"] == "200.00"   # dinero: texto con centavos
    assert fila["margen"] == "3800.00"
    assert fila["margen_pct"] == 95.0

    receta = client.get(f"/api/almuerzos/{lasana}/receta", headers=auth(t["a_dueno"])).json()
    assert {r["nombre"] for r in receta} == {"Fideos", "Salsa"}


def test_vendedor_no_ve_costos(client, escenario):
    t = escenario["tokens"]
    assert client.get("/api/almuerzos/costos", headers=auth(t["a_vendedor"])).status_code == 403
    assert "costo" not in str(client.get("/api/almuerzos", headers=auth(t["a_vendedor"])).json())


def test_receta_con_insumo_de_otro_local_se_rechaza(client, escenario):
    t = escenario["tokens"]
    insumo_b = crear_insumo(client, t["b_dueno"], "Quinoa B", 10, 100)
    plato = crear_almuerzo(client, t["a_dueno"], "Quinoa A", 3000, 5)
    r = client.put(f"/api/almuerzos/{plato}/receta", headers=auth(t["a_dueno"]),
                   json={"ingredientes": [{"insumo_id": insumo_b, "cantidad": 1}]})
    assert r.status_code == 422
