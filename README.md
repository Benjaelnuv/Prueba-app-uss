# Mi Tienda: insumos, almuerzos, pedidos y alimentos

## 1. Servidor (computadora)
    python3 pruebas_e2e.py   # opcional: verifica la API
    python3 server.py        # http://localhost:8000 (base: tienda.db)

## 2. App Flutter (Android y Windows)
    cd app_tienda
    flutter pub get
    flutter run -d windows                # PC (en Windows)
    flutter build apk --release           # APK para Android

En el celular, en el ícono de configuración, escriba la IP de la computadora,
por ejemplo http://192.168.1.20:8000 (mismo wifi).

Las pruebas de la API: `python3 pruebas_e2e.py` (requiere el servidor encendido).
