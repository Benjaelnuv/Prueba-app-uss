import 'package:flutter/material.dart';

import '../modelos.dart';
import '../servicios.dart';
import '../widgets.dart';

const unidades = ['unidad', 'kilo', 'gramo', 'litro', 'paquete', 'caja', 'botella', 'porción'];
const categorias = ['Carnes', 'Verduras', 'Frutas', 'Abarrotes', 'Lácteos', 'Panadería', 'Bebidas', 'General'];

class InsumosScreen extends StatefulWidget {
  const InsumosScreen({super.key});

  @override
  State<InsumosScreen> createState() => _InsumosScreenState();
}

class _InsumosScreenState extends State<InsumosScreen> with Recargable<InsumosScreen> {
  List<Insumo> items = [];

  @override
  String get ruta => '/insumos';

  @override
  void procesar(dynamic json) {
    items = (json as List).map((e) => Insumo.desde(e as Map<String, dynamic>)).toList();
  }

  Future<void> _formulario([Insumo? original]) async {
    final datos = await showDialog<Map<String, dynamic>>(
      context: context,
      builder: (_) => FormularioInsumo(original: original),
    );
    if (datos == null || !mounted) return;
    await ejecutar(
      context,
      () async {
        if (original == null) {
          await api.pedir('POST', '/insumos', datos: datos);
        } else {
          await api.pedir('PUT', '/insumos/${original.id}', datos: datos);
        }
      },
      original == null ? 'Insumo agregado.' : 'Insumo actualizado.',
    );
  }

  Future<void> _borrar(Insumo i) async {
    final ok = await confirmar(context, '¿Eliminar "${i.nombre}"? No se puede deshacer.');
    if (!ok || !mounted) return;
    await ejecutar(context, () async => await api.pedir('DELETE', '/insumos/${i.id}'), 'Insumo eliminado.');
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      floatingActionButton: FloatingActionButton.extended(
        onPressed: () => _formulario(),
        icon: const Icon(Icons.add),
        label: const Text('Nuevo insumo'),
      ),
      body: Cuerpo(
        cargando: cargando,
        error: error,
        reintentar: recargar,
        vacio: items.isEmpty,
        icono: Icons.inventory_2,
        textoVacio: 'Aún no hay insumos.\nToque “Nuevo insumo” para empezar.',
        hijo: ListView.builder(
          padding: const EdgeInsets.fromLTRB(16, 16, 16, 100),
          itemCount: items.length,
          itemBuilder: (_, i) {
            final it = items[i];
            return Aparecer(
              child: Tarjeta(
                color: it.bajo ? Colors.amber.shade100 : null,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Expanded(child: Text(it.nombre, style: Theme.of(context).textTheme.titleLarge)),
                        Chip(label: Text(it.categoria)),
                      ],
                    ),
                    Dato(Icons.scale, 'Quedan ${cantidadTxt(it.stock)} ${it.unidad}', negrita: true),
                    Dato(Icons.sell, 'Precio de venta: ${pesos(it.precio)} por ${it.unidad}'),
                    Dato(Icons.shopping_bag, 'Costo de compra: ${pesos(it.costo)} por ${it.unidad}'),
                    if (it.bajo)
                      const Dato(Icons.warning_amber, 'Poco stock: conviene comprar pronto',
                          negrita: true, color: colorPeligro),
                    Align(
                      alignment: Alignment.centerRight,
                      child: Wrap(
                        spacing: 8,
                        children: [
                          IconButton.filledTonal(
                            tooltip: 'Editar ${it.nombre}',
                            onPressed: () => _formulario(it),
                            icon: const Icon(Icons.edit),
                          ),
                          IconButton.filled(
                            tooltip: 'Eliminar ${it.nombre}',
                            style: IconButton.styleFrom(backgroundColor: colorPeligro),
                            onPressed: () => _borrar(it),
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

class FormularioInsumo extends StatefulWidget {
  const FormularioInsumo({super.key, this.original});
  final Insumo? original;

  @override
  State<FormularioInsumo> createState() => _FormularioInsumoState();
}

class _FormularioInsumoState extends State<FormularioInsumo> {
  final _form = GlobalKey<FormState>();
  late final _nombre = TextEditingController(text: widget.original?.nombre ?? '');
  late final _stock = TextEditingController(text: widget.original == null ? '' : cantidadTxt(widget.original!.stock));
  late final _minimo = TextEditingController(
      text: widget.original == null ? '' : cantidadTxt(widget.original!.stockMinimo));
  late final _costo = TextEditingController(text: widget.original == null ? '' : cantidadTxt(widget.original!.costo));
  late final _precio = TextEditingController(text: widget.original == null ? '' : cantidadTxt(widget.original!.precio));
  late String _unidad = widget.original?.unidad ?? 'unidad';
  late String _categoria = widget.original?.categoria ?? 'General';

  @override
  void dispose() {
    _nombre.dispose();
    _stock.dispose();
    _minimo.dispose();
    _costo.dispose();
    _precio.dispose();
    super.dispose();
  }

  void _guardar() {
    if (!_form.currentState!.validate()) return;
    Navigator.pop(context, {
      'nombre': _nombre.text.trim(),
      'categoria': _categoria,
      'unidad': _unidad,
      'stock': leerNumero(_stock.text),
      'stock_minimo': leerNumero(_minimo.text),
      'costo': leerNumero(_costo.text),
      'precio': leerNumero(_precio.text),
    });
  }

  @override
  Widget build(BuildContext context) {
    final listaUnidades = {...unidades, _unidad}.toList();
    final listaCategorias = {...categorias, _categoria}.toList();
    return AlertDialog(
      title: TituloForm(widget.original == null ? 'Nuevo insumo' : 'Editar insumo'),
      content: SizedBox(
        width: 480,
        child: Form(
          key: _form,
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                TextFormField(
                  controller: _nombre,
                  decoration: const InputDecoration(labelText: 'Nombre del producto', border: OutlineInputBorder()),
                  maxLength: 60,
                  validator: (v) => (v == null || v.trim().isEmpty) ? 'Escriba el nombre.' : null,
                ),
                const SizedBox(height: 8),
                DropdownButtonFormField<String>(
                  initialValue: _categoria,
                  decoration: const InputDecoration(labelText: 'Categoría', border: OutlineInputBorder()),
                  items: listaCategorias.map((c) => DropdownMenuItem(value: c, child: Text(c))).toList(),
                  onChanged: (v) => setState(() => _categoria = v ?? _categoria),
                ),
                const SizedBox(height: 8),
                DropdownButtonFormField<String>(
                  initialValue: _unidad,
                  decoration: const InputDecoration(labelText: '¿Cómo se mide?', border: OutlineInputBorder()),
                  items: listaUnidades.map((u) => DropdownMenuItem(value: u, child: Text(u))).toList(),
                  onChanged: (v) => setState(() => _unidad = v ?? _unidad),
                ),
                const SizedBox(height: 8),
                TextFormField(
                  controller: _stock,
                  keyboardType: const TextInputType.numberWithOptions(decimal: true),
                  decoration: const InputDecoration(labelText: 'Cantidad que tiene hoy', border: OutlineInputBorder()),
                  validator: (v) => validarNumero(v, 'la cantidad actual'),
                ),
                const SizedBox(height: 8),
                TextFormField(
                  controller: _minimo,
                  keyboardType: const TextInputType.numberWithOptions(decimal: true),
                  decoration: const InputDecoration(
                      labelText: 'Avisarme si quedan menos de', border: OutlineInputBorder()),
                  validator: (v) => validarNumero(v, 'el stock mínimo'),
                ),
                const SizedBox(height: 8),
                TextFormField(
                  controller: _costo,
                  keyboardType: const TextInputType.numberWithOptions(decimal: true),
                  decoration: const InputDecoration(
                      labelText: 'Costo de compra (pesos)', border: OutlineInputBorder()),
                  validator: (v) => validarNumero(v, 'el costo'),
                ),
                const SizedBox(height: 8),
                TextFormField(
                  controller: _precio,
                  keyboardType: const TextInputType.numberWithOptions(decimal: true),
                  decoration: const InputDecoration(
                      labelText: 'Precio de venta (pesos)', border: OutlineInputBorder()),
                  validator: (v) => validarNumero(v, 'el precio'),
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
