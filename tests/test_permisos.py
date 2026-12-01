from app.seguridad import crear_token
from tests.ayudas import SECRETO, PASSWORD, auth, login, token_de


def test_login_correcto_y_credenciales_erroneas(client, escenario):
    ok = login(client, "dueno@a.cl")
    assert ok.status_code == 200
    assert ok.json()["rol"] == "dueno"
    assert ok.json()["local_id"] == escenario["local_a"]
    assert ok.json()["usuario_id"] == escenario["usuarios"]["a_dueno"]
    assert login(client, "dueno@a.cl", "otra-clave-incorrecta").status_code == 401
    assert login(client, "nadie@x.cl").status_code == 401


def test_sin_token_o_con_token_alterado_da_401(client, escenario):
    assert client.get("/api/almuerzos").status_code == 401
    alterado = escenario["tokens"]["a_dueno"][:-2] + "xx"
    assert client.get("/api/almuerzos", headers=auth(alterado)).status_code == 401


def test_token_expirado_da_401(client, escenario):
    vencido = crear_token(escenario["usuarios"]["a_dueno"], escenario["local_a"], "dueno", SECRETO, -1)
    assert client.get("/api/almuerzos", headers=auth(vencido)).status_code == 401


def test_vendedor_no_ve_costos_ni_gestiona_usuarios(client, escenario):
    v = auth(escenario["tokens"]["a_vendedor"])
    assert client.get("/api/insumos", headers=v).status_code == 403
    assert client.post("/api/insumos", headers=v, json={"nombre": "Papa"}).status_code == 403
    assert client.post("/api/almuerzos", headers=v, json={"nombre": "Sopa", "precio": 2000}).status_code == 403
    assert client.post("/api/usuarios", headers=v, json={"email": "x@a.cl", "password": PASSWORD}).status_code == 403
    assert client.get("/api/ventas", headers=v).status_code == 403


def test_vendedor_puede_operar_stock_menu_y_ventas(client, escenario):
    v = auth(escenario["tokens"]["a_vendedor"])
    d = auth(escenario["tokens"]["a_dueno"])
    almuerzo = client.post("/api/almuerzos", headers=d, json={"nombre": "Lentejas", "precio": 3500, "porciones_disponibles": 10})
    assert almuerzo.status_code == 201
    assert client.get("/api/stock", headers=v).status_code == 200
    assert client.get("/api/almuerzos", headers=v).status_code == 200
    venta = {"client_uuid": "22222222-2222-2222-2222-222222222222", "medio_pago": "efectivo",
             "items": [{"almuerzo_id": almuerzo.json()["id"], "cantidad": 1}]}
    assert client.post("/api/ventas", headers=v, json=venta).status_code == 201


def test_dueno_gestiona_su_local(client, escenario):
    d = auth(escenario["tokens"]["a_dueno"])
    nuevo = client.post("/api/usuarios", headers=d, json={"email": "nuevo@a.cl", "password": PASSWORD})
    assert nuevo.status_code == 201
    assert nuevo.json()["rol"] == "vendedor"
    assert nuevo.json()["local_id"] == escenario["local_a"]
    assert client.get("/api/insumos", headers=d).status_code == 200
    assert client.get("/api/ventas", headers=d).status_code == 200


def test_solo_superadmin_administra_locales(client, escenario):
    sa = auth(escenario["tokens"]["sa"])
    nuevo = {"nombre": "Minimarket Nuevo", "zona_horaria": "America/Argentina/Buenos_Aires"}
    assert client.post("/api/admin/locales", headers=sa, json=nuevo).status_code == 201
    assert client.post("/api/admin/locales", headers=auth(escenario["tokens"]["a_dueno"]), json=nuevo).status_code == 403
    assert client.post("/api/admin/locales", headers=auth(escenario["tokens"]["a_vendedor"]), json=nuevo).status_code == 403


def test_superadmin_no_opera_datos_de_locales(client, escenario):
    sa = auth(escenario["tokens"]["sa"])
    assert client.get("/api/stock", headers=sa).status_code == 403
    assert client.post("/api/ventas", headers=sa, json={
        "client_uuid": "33333333-3333-3333-3333-333333333333", "medio_pago": "efectivo",
        "items": [{"almuerzo_id": 1, "cantidad": 1}]}).status_code == 403


def test_zona_horaria_invalida_se_rechaza(client, escenario):
    sa = auth(escenario["tokens"]["sa"])
    respuesta = client.post("/api/admin/locales", headers=sa,
                            json={"nombre": "Local raro", "zona_horaria": "Mars/Olympus"})
    assert respuesta.status_code == 422
