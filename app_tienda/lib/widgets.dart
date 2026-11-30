import 'package:flutter/material.dart';

import 'servicios.dart';

const colorPeligro = Color(0xFF9B1C1C);
const colorExito = Color(0xFF14532D);

/// Formato de pesos chilenos: $3.500
String pesos(double n) {
  final signo = n < 0 ? '-' : '';
  final s = n.abs().round().toString();
  final b = StringBuffer();
  for (var i = 0; i < s.length; i++) {
    if (i > 0 && (s.length - i) % 3 == 0) b.write('.');
    b.write(s[i]);
  }
  return '$signo\$$b';
}

/// Cantidad sin decimales innecesarios: 2 | 2.5
String cantidadTxt(double n) {
  if (n == n.truncateToDouble()) return n.toInt().toString();
  return n.toStringAsFixed(2).replaceFirst(RegExp(r'0+$'), '');
}

double leerNumero(String v) => double.parse(v.trim().replaceAll(',', '.'));

String? validarNumero(String? v, String nombre, {bool positivo = false}) {
  if (v == null || v.trim().isEmpty) return 'Escriba $nombre.';
  final n = double.tryParse(v.trim().replaceAll(',', '.'));
  if (n == null) return 'Use solo números, por ejemplo 12 o 3.5.';
  if (n < 0) return 'No puede ser negativo.';
  if (positivo && n == 0) return 'Debe ser mayor que cero.';
  return null;
}

void aviso(BuildContext c, String texto, {bool error = false}) {
  ScaffoldMessenger.of(c)
    ..clearSnackBars()
    ..showSnackBar(SnackBar(
      content: Text(texto, style: const TextStyle(fontSize: 18)),
      backgroundColor: error ? colorPeligro : colorExito,
      behavior: SnackBarBehavior.floating,
      duration: const Duration(seconds: 4),
    ));
}

Future<bool> confirmar(BuildContext c, String pregunta, {String boton = 'Sí, confirmar'}) async {
  final ok = await showDialog<bool>(
    context: c,
    builder: (ctx) => AlertDialog(
      title: const Text('¿Está seguro?', style: TextStyle(fontSize: 24)),
      content: Text(pregunta, style: const TextStyle(fontSize: 20)),
      actions: [
        OutlinedButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('No, volver')),
        FilledButton(
          style: FilledButton.styleFrom(backgroundColor: colorPeligro),
          onPressed: () => Navigator.pop(ctx, true),
          child: Text(boton),
        ),
      ],
    ),
  );
  return ok ?? false;
}

/// Ejecuta una acción contra el servidor y muestra el resultado al usuario.
Future<bool> ejecutar(BuildContext c, Future<void> Function() accion, String mensajeOk) async {
  try {
    await accion();
    if (c.mounted) aviso(c, mensajeOk);
    return true;
  } on ErrorTienda catch (e) {
    if (c.mounted) aviso(c, e.mensaje, error: true);
    return false;
  }
}

/// Carga la lista desde el servidor y se vuelve a cargar cada vez que hay cambios en tiempo real.
mixin Recargable<T extends StatefulWidget> on State<T> {
  String get ruta;
  void procesar(dynamic json);

  bool cargando = true;
  String? error;

  @override
  void initState() {
    super.initState();
    estado.addListener(recargar);
    recargar();
  }

  @override
  void dispose() {
    estado.removeListener(recargar);
    super.dispose();
  }

  Future<void> recargar() async {
    try {
      final json = await api.pedir('GET', ruta);
      if (!mounted) return;
      setState(() {
        procesar(json);
        cargando = false;
        error = null;
      });
    } on ErrorTienda catch (e) {
      if (!mounted) return;
      setState(() {
        error = e.mensaje;
        cargando = false;
      });
    }
  }
}

/// Muestra cargando, error, lista vacía o el contenido.
class Cuerpo extends StatelessWidget {
  const Cuerpo({
    super.key,
    required this.cargando,
    required this.error,
    required this.vacio,
    required this.textoVacio,
    required this.hijo,
    required this.reintentar,
    this.icono = Icons.inbox,
  });

  final bool cargando, vacio;
  final String? error;
  final String textoVacio;
  final Widget hijo;
  final VoidCallback reintentar;
  final IconData icono;

  @override
  Widget build(BuildContext context) {
    if (cargando) return const Center(child: CircularProgressIndicator());
    if (error != null) {
      return Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Icon(Icons.cloud_off, size: 72, color: colorPeligro),
              const SizedBox(height: 12),
              Text(error!, textAlign: TextAlign.center, style: const TextStyle(fontSize: 20)),
              const SizedBox(height: 16),
              FilledButton.icon(
                onPressed: reintentar,
                icon: const Icon(Icons.refresh),
                label: const Text('Intentar de nuevo'),
              ),
            ],
          ),
        ),
      );
    }
    if (vacio) {
      return Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(icono, size: 80, color: Theme.of(context).colorScheme.outline),
              const SizedBox(height: 12),
              Text(textoVacio, textAlign: TextAlign.center, style: const TextStyle(fontSize: 20)),
            ],
          ),
        ),
      );
    }
    return hijo;
  }
}

/// Animación suave de entrada (se desactiva si el celular pide reducir movimiento).
class Aparecer extends StatelessWidget {
  const Aparecer({super.key, required this.child});
  final Widget child;

  @override
  Widget build(BuildContext context) {
    if (MediaQuery.of(context).disableAnimations) return child;
    return TweenAnimationBuilder<double>(
      tween: Tween(begin: 0, end: 1),
      duration: const Duration(milliseconds: 350),
      curve: Curves.easeOutCubic,
      builder: (_, v, hijo) => Opacity(
        opacity: v,
        child: Transform.translate(offset: Offset(0, (1 - v) * 14), child: hijo),
      ),
      child: child,
    );
  }
}

class Tarjeta extends StatelessWidget {
  const Tarjeta({super.key, required this.child, this.color});
  final Widget child;
  final Color? color;

  @override
  Widget build(BuildContext context) {
    return Card(
      color: color,
      margin: const EdgeInsets.only(bottom: 12),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
      child: Padding(padding: const EdgeInsets.all(16), child: child),
    );
  }
}

/// Una línea con ícono y texto grande.
class Dato extends StatelessWidget {
  const Dato(this.icono, this.texto, {super.key, this.negrita = false, this.color});
  final IconData icono;
  final String texto;
  final bool negrita;
  final Color? color;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 3),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(icono, size: 22, color: color),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              texto,
              style: TextStyle(fontSize: 19, fontWeight: negrita ? FontWeight.bold : FontWeight.normal, color: color),
            ),
          ),
        ],
      ),
    );
  }
}

/// Encabezado de formulario dentro de un diálogo.
class TituloForm extends StatelessWidget {
  const TituloForm(this.texto, {super.key});
  final String texto;

  @override
  Widget build(BuildContext context) => Text(texto, style: const TextStyle(fontSize: 24, fontWeight: FontWeight.bold));
}
