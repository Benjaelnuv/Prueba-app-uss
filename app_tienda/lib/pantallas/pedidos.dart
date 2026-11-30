import 'package:flutter/material.dart';

import '../modelos.dart';
import '../servicios.dart';
import '../widgets.dart';

class PedidosScreen extends StatefulWidget {
  const PedidosScreen({super.key});

  @override
  State<PedidosScreen> createState() => _PedidosScreenState();
}

class _PedidosScreenState extends State<PedidosScreen> with Recargable<PedidosScreen> {
  List<Pedido> pedidos = [];
  List<Almuerzo> almuerzos = [];

  final _form = GlobalKey<FormState>();
  final _cliente = TextEditingController();
  final _cantidad = TextEditingController(text: '1');
  int? _almuerzoId;
  bool _enviando = false;

  @override
  String get ruta => '/pedidos';

  @override
  void procesar(dynamic json) {
    pedidos = (json as List).map((e) => Pedido.desde(e as Map<String, dynamic>)).toList();
  }

  /// Además de los pedidos, carga el menú de almuerzos para el formulario.
  @override
  Future<void> recargar() async {
    await super.recargar();
    try {
      final lista = await api.pedir('GET', '/almuerzos') as List;
      if (!mounted) return;
      setState(() {
        almuerzos = lista.map((e) => Almuerzo.desde(e as Map<String, dynamic>)).where((a) => a.activo).toList();
        if (_almuerzoId == null && almuerzos.isNotEmpty) _almuerzoId = almuerzos.first.id;
      });
    } on ErrorTienda {
      // el error de la lista ya se muestra arriba
    }
  }

  @override
  void dispose() {
    _cliente.dispose();
    _cantidad.dispose();
    super.dispose();
  }

  Almuerzo? get _elegido {
    for (final a in almuerzos) {
      if (a.id == _almuerzoId) return a;
    }
    return null;
  }

  Future<void> _registrar() async {
    if (!_form.currentState!.validate() || _almuerzoId == null) return;
    setState(() => _enviando = true);
    final ok = await ejecutar(
      context,
      () async {
        await api.pedir('POST', '/pedidos', datos: {
          'cliente': _cliente.text.trim(),
          'almuerzo_id': _almuerzoId,
          'cantidad': int.parse(_cantidad.text.trim()),
        });
      },
      'Pedido guardado. El stock se actualizó.',
    );
    if (!mounted) return;
    setState(() => _enviando = false);
    if (ok) {
      _cliente.clear();
      _cantidad.text = '1';
    }
  }

  Future<void> _cancelar(Pedido p) async {
    if (!await confirmar(context, 'Cancelar el pedido de ${p.cliente}? El stock volverá a sumarse.') || !mounted) {
      return;
    }
    await ejecutar(context, () async => await api.pedir('DELETE', '/pedidos/${p.id}'), 'Pedido cancelado.');
  }

  @override
  Widget build(BuildContext context) {
    final elegido = _elegido;
    return ListView(
      padding: const EdgeInsets.all(16),
      children: [
        Aparecer(
          child: Tarjeta(
            child: Form(
              key: _form,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Text('Nuevo pedido', style: Theme.of(context).textTheme.titleLarge),
                  const SizedBox(height: 4),
                  const Text('Anote lo que pidió el cliente por WhatsApp.', style: TextStyle(fontSize: 17)),
                  const SizedBox(height: 12),
                  TextFormField(
                    controller: _cliente,
                    maxLength: 60,
                    decoration: const InputDecoration(labelText: 'Nombre del cliente', border: OutlineInputBorder()),
                    validator: (v) => (v == null || v.trim().isEmpty) ? 'Escriba el nombre del cliente.' : null,
                  ),
                  const SizedBox(height: 8),
                  DropdownButtonFormField<int>(
                    initialValue: almuerzos.any((a) => a.id == _almuerzoId) ? _almuerzoId : null,
                    isExpanded: true,
                    decoration: const InputDecoration(labelText: '¿Qué almuerzo pidió?', border: OutlineInputBorder()),
                    items: almuerzos
                        .map((a) => DropdownMenuItem(value: a.id, child: Text('${a.nombre} · ${pesos(a.precio)}')))
                        .toList(),
                    onChanged: (v) => setState(() => _almuerzoId = v),
                  ),
                  const SizedBox(height: 8),
                  TextFormField(
                    controller: _cantidad,
                    keyboardType: TextInputType.number,
                    decoration: const InputDecoration(labelText: '¿Cuántos?', border: OutlineInputBorder()),
                    validator: (v) {
                      final n = int.tryParse((v ?? '').trim());
                      if (n == null || n <= 0) return 'Escriba un número entero mayor que cero.';
                      return null;
                    },
                  ),
                  if (elegido != null) ...[
                    const SizedBox(height: 8),
                    Text(
                      'Total: ${pesos(elegido.precio * (int.tryParse(_cantidad.text) ?? 0))}',
                      style: const TextStyle(fontSize: 20, fontWeight: FontWeight.bold),
                    ),
                  ],
                  const SizedBox(height: 12),
                  FilledButton.icon(
                    onPressed: _enviando || almuerzos.isEmpty ? null : _registrar,
                    icon: const Icon(Icons.check),
                    label: Text(almuerzos.isEmpty ? 'Primero cree un almuerzo' : 'Guardar pedido'),
                    style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(56)),
                  ),
                ],
              ),
            ),
          ),
        ),
        const SizedBox(height: 8),
        Text('Pedidos recientes', style: Theme.of(context).textTheme.titleLarge),
        const SizedBox(height: 8),
        if (cargando) const Center(child: Padding(padding: EdgeInsets.all(16), child: CircularProgressIndicator())),
        if (error != null)
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 12),
            child: Text(error!, style: const TextStyle(fontSize: 18, color: colorPeligro)),
          ),
        if (!cargando && error == null && pedidos.isEmpty)
          const Padding(
            padding: EdgeInsets.all(12),
            child: Text('Aún no hay pedidos.', style: TextStyle(fontSize: 18)),
          ),
        for (final p in pedidos)
          Aparecer(
            child: Tarjeta(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(p.cliente, style: Theme.of(context).textTheme.titleMedium),
                  Dato(Icons.restaurant, '${p.cantidad} × ${p.almuerzo}'),
                  Dato(Icons.payments, 'Total: ${pesos(p.total)}', negrita: true),
                  Dato(Icons.trending_up, 'Ganancia: ${pesos(p.ganancia)}',
                      color: p.ganancia >= 0 ? Colors.green.shade800 : colorPeligro),
                  Dato(Icons.schedule, p.fecha),
                  Align(
                    alignment: Alignment.centerRight,
                    child: OutlinedButton.icon(
                      onPressed: () => _cancelar(p),
                      icon: const Icon(Icons.undo),
                      label: const Text('Cancelar pedido'),
                    ),
                  ),
                ],
              ),
            ),
          ),
      ],
    );
  }
}
