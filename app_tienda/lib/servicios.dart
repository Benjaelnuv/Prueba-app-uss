import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;

/// Error que se muestra al usuario en lenguaje simple.
class ErrorTienda implements Exception {
  ErrorTienda(this.mensaje);
  final String mensaje;

  @override
  String toString() => mensaje;
}

/// Conexión con el servidor central y eventos en tiempo real (Server-Sent Events).
/// Cada cambio hecho en cualquier dispositivo sube [version] y las pantallas se recargan.
class Estado extends ChangeNotifier {
  String url = Platform.isAndroid ? 'http://10.0.2.2:8000' : 'http://localhost:8000';
  bool conectado = false;
  int version = 0;
  http.Client? _cliente;

  void iniciar() {
    _bucleEventos();
  }

  void cambiarUrl(String nueva) {
    url = nueva.trim().replaceAll(RegExp(r'/+$'), '');
    _cliente?.close(); // fuerza una reconexión con la nueva dirección
    notifyListeners();
  }

  Future<void> _bucleEventos() async {
    while (true) {
      _cliente = http.Client();
      try {
        final respuesta = await _cliente!
            .send(http.Request('GET', Uri.parse('$url/api/eventos')))
            .timeout(const Duration(seconds: 5));
        _marcar(true);
        version++; // al conectar, pedir datos frescos
        notifyListeners();
        final lineas = respuesta.stream.transform(utf8.decoder).transform(const LineSplitter());
        await for (final linea in lineas) {
          if (linea.startsWith('data:')) {
            version++;
            notifyListeners();
          }
        }
      } catch (_) {
        // sin conexión: se reintenta más abajo
      }
      _marcar(false);
      _cliente?.close();
      await Future<void>.delayed(const Duration(seconds: 3));
    }
  }

  void _marcar(bool ok) {
    if (conectado != ok) {
      conectado = ok;
      notifyListeners();
    }
  }
}

/// Llamadas HTTP a la API. Convierte cualquier fallo en un [ErrorTienda] legible.
class Api {
  Api(this._estado);
  final Estado _estado;

  Future<dynamic> pedir(String metodo, String ruta, {Map<String, dynamic>? datos}) async {
    final uri = Uri.parse('${_estado.url}/api$ruta');
    final cabeceras = {'Content-Type': 'application/json; charset=utf-8'};
    final cuerpo = datos == null ? null : jsonEncode(datos);
    const espera = Duration(seconds: 8);
    try {
      final http.Response r;
      switch (metodo) {
        case 'GET':
          r = await http.get(uri).timeout(espera);
        case 'POST':
          r = await http.post(uri, headers: cabeceras, body: cuerpo).timeout(espera);
        case 'PUT':
          r = await http.put(uri, headers: cabeceras, body: cuerpo).timeout(espera);
        default:
          r = await http.delete(uri).timeout(espera);
      }
      final respuesta = r.body.isEmpty ? null : jsonDecode(r.body);
      if (r.statusCode >= 400) {
        final msg = respuesta is Map && respuesta['error'] is String
            ? respuesta['error'] as String
            : 'Algo salió mal (código ${r.statusCode}).';
        throw ErrorTienda(msg);
      }
      return respuesta;
    } on TimeoutException {
      throw ErrorTienda('El servidor no responde. Revise la conexión.');
    } on SocketException {
      throw ErrorTienda('No se encuentra el servidor. Revise la dirección en Configuración.');
    } on http.ClientException {
      throw ErrorTienda('No se encuentra el servidor. Revise la dirección en Configuración.');
    } on FormatException {
      throw ErrorTienda('Respuesta inesperada del servidor.');
    }
  }
}

final Estado estado = Estado();
final Api api = Api(estado);
