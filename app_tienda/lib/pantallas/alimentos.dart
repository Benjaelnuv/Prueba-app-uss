import 'package:flutter/material.dart';

import '../modelos.dart';
import '../servicios.dart';
import '../widgets.dart';

const tipos = {
  'entrada': ('Entrada (llegó mercadería)', Icons.add_box, Color(0xFF14532D)),
  'salida': ('Salida (se usó)', Icons.outbox, Color(0xFF1D4ED8)),
  'merma': ('Merma (se echó a perder)', Icons.delete_sweep, Color(0xFFB45309)),
  'vencido': ('Vencido (se botó)', Icons.event_busy, Color(0xFF9B1C1C)),
};

class AlimentosScreen extends StatefulWidget {
  const AlimentosScreen({super.key});

  @override
  State<AlimentosScreen> createState() => _AlimentosScreenState();
}

class _AlimentosScreenState extends State<AlimentosScreen> with Recargable<AlimentosScreen> {
  List<Movimiento> items = [];

  @override
  String get ruta => '/alimentos';

  @override
  void procesar(dynamic json) {
    items = (json as List).map((e) => Movimiento.desde(e as Map<String, dynamic>)).toList();
  }

  Future<void> _formulario([Movimiento? original]) async {
    final insumos = await cargarInsumos().catchError((_) => <Insumo>[]);
    if (!mounted) return;
    final datos = await showDialog<Map<String, dynamic>>(
      context: context,
      builder: (_) => FormularioMovimiento(original: original, insumos: insumos),
    );
    if (datos == null || !mounted) return;
    await ejecutar(
      context,
      () async {
        if (original == null) {
          await api.pedir('POST', '/alimentos', datos: datos);
        } else {
          await api.pedir('PUT', '/alimentos/${original.id}', datos: datos);
        }
      },
      original == null ? 'Movimiento registrado. El stock se actualizó.' : 'Movimiento actualizado.',
    );
  }

  Future<void> _borrar(Movimiento m) async {
    final ok = await confirmar(context,
        '¿Eliminar este registro? El stock de ${m.insumo} se ajustará para deshacer su efecto.');
    if (!ok || !mounted) return;
    await ejecutar(context, () async => await api.pedir('DELETE', '/alimentos/${m.id}'), 'Registro eliminado.');
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      floatingActionButton: FloatingActionButton.extended(
        onPressed: () => _formulario(),
        icon: const Icon(Icons.add),
        label: const Text('Registrar movimiento'),
      ),
      body: Cuerpo(
        cargando: cargando,
        error: error,
        reintentar: recargar,
        vacio: items.isEmpty,
        icono: Icons.eco,
        textoVacio: 'Aún no hay movimientos de alimentos.\nRegistre la llegada o salida de mercadería.',
        hijo: ListView.builder(
          padding: const EdgeInsets.fromLTRB(16, 16, 16, 100),
          itemCount: items.length,
          itemBuilder: (_, i) {
            final m = items[i];
            final (titulo, icono, color) = tipos[m.tipo] ?? ('Movimiento', Icons.swap_horiz, Colors.black);
            return Aparecer(
              child: Tarjeta(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Icon(icono, color: color, size: 30),
                        const SizedBox(width: 10),
                        Expanded(child: Text(titulo, style: TextStyle(fontSize: 18, fontWeight: FontWeight.bold, color: color))),
                      ],
                    ),
                    const SizedBox(height: 6),
                    Dato(Icons.inventory_2, '${cantidadTxt(m.cantidad)} ${m.unidad} de ${m.insumo}', negrita: true),
                    Dato(Icons.schedule, 'Fecha y hora: ${m.fecha}'),
                    if (m.vencimiento != null) Dato(Icons.event, 'Vence: ${m.vencimiento}'),
                    if (m.observacion.isNotEmpty) Dato(Icons.notes, m.observacion),
                    Align(
                      alignment: Alignment.centerRight,
                      child: Wrap(
                        spacing: 8,
                        children: [
                          IconButton.filledTonal(
                              tooltip: 'Editar registro', onPressed: () => _formulario(m), icon: const Icon(Icons.edit)),
                          IconButton.filled(
                            tooltip: 'Eliminar registro',
                            style: IconButton.styleFrom(backgroundColor: colorPeligro),
                            onPressed: () => _borrar(m),
                            icon: const Icon(Icons.delete),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
              ),
            );
          },
        ),
      ),
    );
  }
}

class FormularioMovimiento extends StatefulWidget {
  const FormularioMovimiento({super.key, this.original, required this.insumos});
  final Movimiento? original;
  final List<Insumo> insumos;

  @override
  State<FormularioMovimiento> createState() => _FormularioMovimientoState();
}

class _FormularioMovimientoState extends State<FormularioMovimiento> {
  final _form = GlobalKey<FormState>();
  late int? _insumoId = widget.original?.insumoId ?? (widget.insumos.isEmpty ? null : widget.insumos.first.id);
  late String _tipo = widget.original?.tipo ?? 'entrada';
  late final _cantidad = TextEditingController(
      text: widget.original == null ? '' : cantidadTxt(widget.original!.cantidad));
  late final _observacion = TextEditingController(text: widget.original?.observacion ?? '');
  late String? _vencimiento = widget.original?.vencimiento;

  @override
  void dispose() {
    _cantidad.dispose();
    _observacion.dispose();
    super.dispose();
  }

  Future<void> _elegirFecha() async {
    final inicial = DateTime.tryParse(_vencimiento ?? '') ?? DateTime.now();
    final fecha = await showDatePicker(
      context: context,
      initialDate: inicial,
      firstDate: DateTime(2020),
      lastDate: DateTime(2035),
      helpText: 'Fecha de vencimiento',
    );
    if (fecha != null) {
      setState(() => _vencimiento = '${fecha.year}-${fecha.month.toString().padLeft(2, '0')}-${fecha.day.toString().padLeft(2, '0')}');
    }
  }

  void _guardar() {
    if (!_form.currentState!.validate() || _insumoId == null) return;
    Navigator.pop(context, {
      'insumo_id': _insumoId,
      'tipo': _tipo,
      'cantidad': leerNumero(_cantidad.text),
      'vencimiento': _vencimiento,
      'observacion': _observacion.text.trim(),
    });
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: TituloForm(widget.original == null ? 'Registrar movimiento' : 'Editar movimiento'),
      content: SizedBox(
        width: 480,
        child: Form(
          key: _form,
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                DropdownButtonFormField<int>(
                  initialValue: widget.insumos.any((i) => i.id == _insumoId) ? _insumoId : null,
                  isExpanded: true,
                  decoration: const InputDecoration(labelText: 'Producto', border: OutlineInputBorder()),
                  items: widget.insumos.map((i) => DropdownMenuItem(value: i.id, child: Text(i.nombre))).toList(),
                  onChanged: (v) => setState(() => _insumoId = v),
                ),
                const SizedBox(height: 12),
                const Text('¿Qué pasó con el producto?', style: TextStyle(fontSize: 18, fontWeight: FontWeight.bold)),
                const SizedBox(height: 6),
                for (final e in tipos.entries)
                  RadioListTile<String>(
                    contentPadding: EdgeInsets.zero,
                    value: e.key,
                    groupValue: _tipo,
                    title: Text(e.value.$1, style: const TextStyle(fontSize: 18)),
                    onChanged: (v) => setState(() => _tipo = v ?? _tipo),
                  ),
                const SizedBox(height: 8),
                TextFormField(
                  controller: _cantidad,
                  keyboardType: const TextInputType.numberWithOptions(decimal: true),
                  decoration: const InputDecoration(labelText: 'Cantidad', border: OutlineInputBorder()),
                  validator: (v) => validarNumero(v, 'la cantidad', positivo: true),
                ),
                const SizedBox(height: 12),
                OutlinedButton.icon(
                  onPressed: _elegirFecha,
                  icon: const Icon(Icons.event),
                  label: Text(_vencimiento == null ? 'Elegir fecha de vencimiento (opcional)' : 'Vence: $_vencimiento'),
                ),
                if (_vencimiento != null)
                  TextButton(onPressed: () => setState(() => _vencimiento = null), child: const Text('Quitar fecha')),
                const SizedBox(height: 8),
                TextFormField(
                  controller: _observacion,
                  maxLength: 200,
                  decoration: const InputDecoration(labelText: 'Observación (proveedor, motivo…)', border: OutlineInputBorder()),
                ),
              ],
            ),
          ),
        ),
      ),
      actions: [
        OutlinedButton(onPressed: () => Navigator.pop(context), child: const Text('Cancelar')),
        FilledButton(onPressed: _guardar, child: const Text('Guardar')),
      ],
    );
  }
}
