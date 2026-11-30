import 'package:flutter/material.dart';

import '../modelos.dart';
import '../servicios.dart';
import '../widgets.dart';

class AlmuerzosScreen extends StatefulWidget {
  const AlmuerzosScreen({super.key});

  @override
  State<AlmuerzosScreen> createState() => _AlmuerzosScreenState();
}

class _AlmuerzosScreenState extends State<AlmuerzosScreen> with Recargable<AlmuerzosScreen> {
  List<Almuerzo> items = [];

  @override
  String get ruta => '/almuerzos';

  @override
  void procesar(dynamic json) {
    items = (json as List).map((e) => Almuerzo.desde(e as Map<String, dynamic>)).toList();
  }

  Future<void> _formulario([Almuerzo? original]) async {
    final insumos = await cargarInsumos().catchError((_) => <Insumo>[]);
    if (!mounted) return;
    final datos = await showDialog<Map<String, dynamic>>(
      context: context,
      builder: (_) => FormularioAlmuerzo(original: original, insumos: insumos),
    );
    if (datos == null || !mounted) return;
    await ejecutar(
      context,
      () async {
        if (original == null) {
          await api.pedir('POST', '/almuerzos', datos: datos);
        } else {
          await api.pedir('PUT', '/almuerzos/${original.id}', datos: datos);
        }
      },
      original == null ? 'Almuerzo creado.' : 'Almuerzo actualizado.',
    );
  }

  Future<void> _eliminar(Almuerzo a) async {
    final texto = a.usado
        ? '"${a.nombre}" ya tiene ventas, así que se ocultará del menú pero el historial se conserva. ¿Continuar?'
        : '¿Eliminar "${a.nombre}"? No se puede deshacer.';
    if (!await confirmar(context, texto) || !mounted) return;
    await ejecutar(
      context,
      () async {
        final r = await api.pedir('DELETE', '/almuerzos/${a.id}') as Map<String, dynamic>;
        if (mounted && r['desactivado'] == true) aviso(context, 'Almuerzo ocultado del menú.');
      },
      'Almuerzo eliminado.',
    );
  }

  @override
  Widget build(BuildContext context) {
    final tema = Theme.of(context).textTheme;
    return Scaffold(
      floatingActionButton: FloatingActionButton.extended(
        onPressed: () => _formulario(),
        icon: const Icon(Icons.restaurant),
        label: const Text('Nuevo almuerzo'),
      ),
      body: Cuerpo(
        cargando: cargando,
        error: error,
        reintentar: recargar,
        vacio: items.isEmpty,
        icono: Icons.restaurant_menu,
        textoVacio: 'Aún no hay almuerzos en el menú.\nToque “Nuevo almuerzo” para crear el primero.',
        hijo: ListView.builder(
          padding: const EdgeInsets.fromLTRB(16, 16, 16, 100),
          itemCount: items.length,
          itemBuilder: (_, i) {
            final a = items[i];
            final ganancia = a.ganancia >= 0 ? Colors.green.shade800 : colorPeligro;
            return Aparecer(
              child: Tarjeta(
                color: a.activo ? null : Colors.grey.shade200,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Expanded(child: Text(a.nombre, style: tema.titleLarge)),
                        Chip(label: Text(a.activo ? 'En el menú' : 'Oculto')),
                      ],
                    ),
                    if (a.descripcion.isNotEmpty) Dato(Icons.notes, a.descripcion),
                    const Divider(),
                    Dato(Icons.sell, 'Precio de venta: ${pesos(a.precio)}', negrita: true),
                    Dato(Icons.shopping_bag, 'Costo: ${pesos(a.costo)}'),
                    Dato(Icons.trending_up, 'Ganancia: ${pesos(a.ganancia)} (margen ${a.margen}%)',
                        negrita: true, color: ganancia),
                    Dato(Icons.inventory, a.disponibles > 0
                        ? 'Alcanza para ${a.disponibles} almuerzo(s) más'
                        : 'Sin stock para preparar este almuerzo'),
                    ExpansionTile(
                      tilePadding: EdgeInsets.zero,
                      title: const Text('Ver receta', style: TextStyle(fontSize: 18)),
                      children: [
                        for (final r in a.receta)
                          ListTile(
                            dense: true,
                            contentPadding: EdgeInsets.zero,
                            title: Text('${r.nombre}: ${cantidadTxt(r.cantidad)} ${r.unidad}',
                                style: const TextStyle(fontSize: 17)),
                            trailing: Text(pesos(r.cantidad * r.costo), style: const TextStyle(fontSize: 17)),
                          ),
                      ],
                    ),
                    Align(
                      alignment: Alignment.centerRight,
                      child: Wrap(
                        spacing: 8,
                        children: [
                          IconButton.filledTonal(
                              tooltip: 'Editar ${a.nombre}',
                              onPressed: () => _formulario(a),
                              icon: const Icon(Icons.edit)),
                          IconButton.filled(
                            tooltip: 'Eliminar ${a.nombre}',
                            style: IconButton.styleFrom(backgroundColor: colorPeligro),
                            onPressed: () => _eliminar(a),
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

class _Linea {
  _Linea({this.insumoId, String cantidad = ''}) : cantidad = TextEditingController(text: cantidad);
  int? insumoId;
  final TextEditingController cantidad;
}

class FormularioAlmuerzo extends StatefulWidget {
  const FormularioAlmuerzo({super.key, this.original, required this.insumos});
  final Almuerzo? original;
  final List<Insumo> insumos;

  @override
  State<FormularioAlmuerzo> createState() => _FormularioAlmuerzoState();
}

class _FormularioAlmuerzoState extends State<FormularioAlmuerzo> {
  final _form = GlobalKey<FormState>();
  late final _nombre = TextEditingController(text: widget.original?.nombre ?? '');
  late final _descripcion = TextEditingController(text: widget.original?.descripcion ?? '');
  late final _precio = TextEditingController(text: widget.original == null ? '' : cantidadTxt(widget.original!.precio));
  late final List<_Linea> _lineas = widget.original == null
      ? [_Linea()]
      : widget.original!.receta
          .map((r) => _Linea(insumoId: r.insumoId, cantidad: cantidadTxt(r.cantidad)))
          .toList();

  @override
  void dispose() {
    _nombre.dispose();
    _descripcion.dispose();
    _precio.dispose();
    for (final l in _lineas) {
      l.cantidad.dispose();
    }
    super.dispose();
  }

  Insumo? _insumo(int? id) {
    for (final i in widget.insumos) {
      if (i.id == id) return i;
    }
    return null;
  }

  /// Costos y ganancia en vivo, mientras se arma la receta.
  ({double costo, double precio, double ganancia, double margen}) _calculos() {
    var costo = 0.0;
    for (final l in _lineas) {
      final i = _insumo(l.insumoId);
      final q = double.tryParse(l.cantidad.text.trim().replaceAll(',', '.')) ?? 0;
      if (i != null) costo += i.costo * q;
    }
    final precio = double.tryParse(_precio.text.trim().replaceAll(',', '.')) ?? 0;
    final ganancia = precio - costo;
    return (costo: costo, precio: precio, ganancia: ganancia, margen: precio > 0 ? ganancia / precio * 100 : 0);
  }

  void _guardar() {
    if (!_form.currentState!.validate()) return;
    final receta = <Map<String, dynamic>>[];
    for (final l in _lineas) {
      if (l.insumoId == null) {
        aviso(context, 'Elija un ingrediente en cada línea o quite las vacías.', error: true);
        return;
      }
      receta.add({'insumo_id': l.insumoId, 'cantidad': leerNumero(l.cantidad.text)});
    }
    if (receta.isEmpty) {
      aviso(context, 'El almuerzo necesita al menos un ingrediente.', error: true);
      return;
    }
    Navigator.pop(context, {
      'nombre': _nombre.text.trim(),
      'descripcion': _descripcion.text.trim(),
      'precio': leerNumero(_precio.text),
      'receta': receta,
    });
  }

  @override
  Widget build(BuildContext context) {
    final c = _calculos();
    return AlertDialog(
      title: TituloForm(widget.original == null ? 'Nuevo almuerzo' : 'Editar almuerzo'),
      content: SizedBox(
        width: 520,
        child: Form(
          key: _form,
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                TextFormField(
                  controller: _nombre,
                  decoration: const InputDecoration(labelText: 'Nombre del almuerzo', border: OutlineInputBorder()),
                  validator: (v) => (v == null || v.trim().isEmpty) ? 'Escriba el nombre.' : null,
                ),
                const SizedBox(height: 8),
                TextFormField(
                  controller: _descripcion,
                  decoration: const InputDecoration(labelText: 'Descripción (opcional)', border: OutlineInputBorder()),
                ),
                const SizedBox(height: 8),
                TextFormField(
                  controller: _precio,
                  onChanged: (_) => setState(() {}),
                  keyboardType: const TextInputType.numberWithOptions(decimal: true),
                  decoration: const InputDecoration(labelText: 'Precio de venta (pesos)', border: OutlineInputBorder()),
                  validator: (v) => validarNumero(v, 'el precio'),
                ),
                const SizedBox(height: 16),
                Text('Ingredientes de la receta', style: Theme.of(context).textTheme.titleMedium),
                const SizedBox(height: 8),
                for (var idx = 0; idx < _lineas.length; idx++)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 10),
                    child: Row(
                      children: [
                        Expanded(
                          flex: 3,
                          child: DropdownButtonFormField<int>(
                            initialValue: _lineas[idx].insumoId,
                            isExpanded: true,
                            decoration: const InputDecoration(labelText: 'Ingrediente', border: OutlineInputBorder()),
                            items: widget.insumos
                                .map((i) => DropdownMenuItem(value: i.id, child: Text(i.nombre, overflow: TextOverflow.ellipsis)))
                                .toList(),
                            onChanged: (v) => setState(() => _lineas[idx].insumoId = v),
                          ),
                        ),
                        const SizedBox(width: 8),
                        Expanded(
                          flex: 2,
                          child: TextFormField(
                            controller: _lineas[idx].cantidad,
                            onChanged: (_) => setState(() {}),
                            keyboardType: const TextInputType.numberWithOptions(decimal: true),
                            decoration: InputDecoration(
                              labelText: 'Cantidad (${_insumo(_lineas[idx].insumoId)?.unidad ?? '…'})',
                              border: const OutlineInputBorder(),
                            ),
                            validator: (v) => validarNumero(v, 'la cantidad', positivo: true),
                          ),
                        ),
                        IconButton(
                          tooltip: 'Quitar ingrediente',
                          onPressed: _lineas.length > 1
                              ? () => setState(() {
                                    _lineas[idx].cantidad.dispose();
                                    _lineas.removeAt(idx);
                                  })
                              : null,
                          icon: const Icon(Icons.remove_circle_outline),
                        ),
                      ],
                    ),
                  ),
                OutlinedButton.icon(
                  onPressed: () => setState(() => _lineas.add(_Linea())),
                  icon: const Icon(Icons.add),
                  label: const Text('Agregar ingrediente'),
                ),
                const SizedBox(height: 16),
                Container(
                  padding: const EdgeInsets.all(12),
                  decoration: BoxDecoration(
                    color: Colors.green.shade50,
                    borderRadius: BorderRadius.circular(12),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Dato(Icons.shopping_bag, 'Costo: ${pesos(c.costo)}'),
                      Dato(Icons.sell, 'Precio: ${pesos(c.precio)}'),
                      Dato(Icons.trending_up, 'Ganancia: ${pesos(c.ganancia)} (margen ${c.margen.toStringAsFixed(1)}%)',
                          negrita: true, color: c.ganancia >= 0 ? Colors.green.shade800 : colorPeligro),
                    ],
                  ),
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
