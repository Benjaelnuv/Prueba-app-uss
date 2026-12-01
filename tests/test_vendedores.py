"""Gestión de vendedores: listar, desactivar/reactivar y revocación inmediata del acceso."""
from tests.ayudas import PASSWORD, auth, login, sql, token_de
from tests.fabrica import nuevo_uuid


def test_dueno_lista_solo_los_vendedores_de_su_local(client, escenario):
    r = client.get("/api/usuarios", headers=auth(escenario["tokens"]["a_dueno"]))
    assert r.status_code == 200
    correos = [u["email"] for u in r.json()]
    assert correos == ["vendedor@a.cl"]           # no aparece el dueño, ni vendedores de B
    assert r.json()[0]["activo"] is True


def test_vendedor_no_puede_listar_ni_desactivar(client, escenario):
    v = auth(escenario["tokens"]["a_vendedor"])
    assert client.get("/api/usuarios", headers=v).status_code == 403
    assert client.patch(f"/api/usuarios/{escenario['usuarios']['a_vendedor']}", headers=v,
                        json={"activo": False}).status_code == 403


def test_desactivar_revoca_el_acceso_de_inmediato_aunque_el_token_siga_vigente(client, escenario):
    t = escenario["tokens"]
    vendedor_id = escenario["usuarios"]["a_vendedor"]
    assert client.get("/api/stock", headers=auth(t["a_vendedor"])).status_code == 200   # token válido

    r = client.patch(f"/api/usuarios/{vendedor_id}", headers=auth(t["a_dueno"]), json={"activo": False})
    assert r.status_code == 200 and r.json()["activo"] is False

    # El mismo token, todavía sin expirar, ya no sirve
    assert client.get("/api/stock", headers=auth(t["a_vendedor"])).status_code == 403
    assert client.post("/api/ventas", headers=auth(t["a_vendedor"]), json={
        "client_uuid": nuevo_uuid(), "medio_pago": "efectivo", "items": [{"almuerzo_id": 1, "cantidad": 1}]}).status_code == 403
    # Y no puede iniciar sesión de nuevo
    assert login(client, "vendedor@a.cl", PASSWORD).status_code == 403


def test_reactivar_devuelve_el_acceso(client, escenario):
    t = escenario["tokens"]
    vendedor_id = escenario["usuarios"]["a_vendedor"]
    client.patch(f"/api/usuarios/{vendedor_id}", headers=auth(t["a_dueno"]), json={"activo": False})
    client.patch(f"/api/usuarios/{vendedor_id}", headers=auth(t["a_dueno"]), json={"activo": True})
    assert login(client, "vendedor@a.cl", PASSWORD).status_code == 200


def test_dueno_no_puede_tocar_vendedores_de_otro_local_ni_a_si_mismo(client, escenario):
    t = escenario["tokens"]
    # vendedor de B, desde el dueño de A
    assert client.patch(f"/api/usuarios/{escenario['usuarios']['b_vendedor']}", headers=auth(t["a_dueno"]),
                        json={"activo": False}).status_code == 404
    # el dueño de A intentando desactivarse a sí mismo (no es vendedor)
    assert client.patch(f"/api/usuarios/{escenario['usuarios']['a_dueno']}", headers=auth(t["a_dueno"]),
                        json={"activo": False}).status_code == 404
    assert sql("SELECT activo FROM usuarios WHERE id = %s", (escenario["usuarios"]["b_vendedor"],))[0]["activo"] is True


def test_suspender_un_local_bloquea_tambien_a_sus_vendedores(client, escenario):
    t = escenario["tokens"]
    client.post(f"/api/admin/locales/{escenario['local_a']}/estado", headers=auth(t["sa"]), json={"estado": "suspendido"})
    assert client.get("/api/stock", headers=auth(t["a_vendedor"])).status_code == 403
