import 'servicios.dart';

double _d(dynamic v) => (v as num).toDouble();

class Insumo {
  Insumo({
    required this.id,
    required this.nombre,
    required this.categoria,
    required this.unidad,
    required this.stock,
    required this.stockMinimo,
    required this.costo,
    required this.precio,
  });

  factory Insumo.desde(Map<String, dynamic> j) => Insumo(
        id: j['id'] as int,
        nombre: j['nombre'] as String,
        categoria: j['categoria'] as String,
        unidad: j['unidad'] as String,
        stock: _d(j['stock']),
        stockMinimo: _d(j['stock_minimo']),
        costo: _d(j['costo']),
        precio: _d(j['precio']),
      );

  final int id;
  final String nombre, categoria, unidad;
  final double stock, stockMinimo, costo, precio;

  bool get bajo => stock <= stockMinimo;
}

class ItemReceta {
  ItemReceta({required this.insumoId, required this.nombre, required this.unidad, required this.cantidad, required this.costo});

  factory ItemReceta.desde(Map<String, dynamic> j) => ItemReceta(
        insumoId: j['insumo_id'] as int,
        nombre: j['nombre'] as String,
        unidad: j['unidad'] as String,
        cantidad: _d(j['cantidad']),
        costo: _d(j['costo']),
      );

  final int insumoId;
  final String nombre, unidad;
  final double cantidad, costo;
}

class Almuerzo {
  Almuerzo({
    required this.id,
    required this.nombre,
    required this.descripcion,
    required this.precio,
    required this.activo,
    required this.receta,
    required this.costo,
    required this.ganancia,
    required this.margen,
    required this.disponibles,
    required this.usado,
  });

  factory Almuerzo.desde(Map<String, dynamic> j) => Almuerzo(
        id: j['id'] as int,
        nombre: j['nombre'] as String,
        descripcion: j['descripcion'] as String,
        precio: _d(j['precio']),
        activo: j['activo'] as bool,
        receta: (j['receta'] as List).map((e) => ItemReceta.desde(e as Map<String, dynamic>)).toList(),
        costo: _d(j['costo']),
        ganancia: _d(j['ganancia']),
        margen: _d(j['margen']),
        disponibles: j['disponibles'] as int,
        usado: j['usado'] as bool,
      );

  final int id;
  final String nombre, descripcion;
  final double precio, costo, ganancia, margen;
  final bool activo, usado;
  final List<ItemReceta> receta;
  final int disponibles;
}

class Pedido {
  Pedido({
    required this.id,
    required this.cliente,
    required this.almuerzo,
    required this.cantidad,
    required this.total,
    required this.ganancia,
    required this.fecha,
  });

  factory Pedido.desde(Map<String, dynamic> j) => Pedido(
        id: j['id'] as int,
        cliente: j['cliente'] as String,
        almuerzo: j['almuerzo_nombre'] as String,
        cantidad: j['cantidad'] as int,
        total: _d(j['total']),
        ganancia: _d(j['ganancia']),
        fecha: j['fecha'] as String,
      );

  final int id, cantidad;
  final String cliente, almuerzo, fecha;
  final double total, ganancia;
}

class Movimiento {
  Movimiento({
    required this.id,
    required this.insumoId,
    required this.insumo,
    required this.unidad,
    required this.tipo,
    required this.cantidad,
    required this.vencimiento,
    required this.observacion,
    required this.fecha,
  });

  factory Movimiento.desde(Map<String, dynamic> j) => Movimiento(
        id: j['id'] as int,
        insumoId: j['insumo_id'] as int,
        insumo: j['insumo'] as String,
        unidad: j['unidad'] as String,
        tipo: j['tipo'] as String,
        cantidad: _d(j['cantidad']),
        vencimiento: j['vencimiento'] as String?,
        observacion: j['observacion'] as String,
        fecha: j['fecha'] as String,
      );

  final int id, insumoId;
  final String insumo, unidad, tipo, observacion, fecha;
  final double cantidad;
  final String? vencimiento;
}

class Bloque {
  Bloque.desde(Map<String, dynamic> j)
      : ventas = j['ventas'] as int,
        ingresos = _d(j['ingresos']),
        costos = _d(j['costos']),
        ganancia = _d(j['ganancia']),
        margen = _d(j['margen']);

  final int ventas;
  final double ingresos, costos, ganancia, margen;
}

class Resumen {
  Resumen.desde(Map<String, dynamic> j)
      : hoy = Bloque.desde(j['hoy'] as Map<String, dynamic>),
        total = Bloque.desde(j['total'] as Map<String, dynamic>),
        insumosBajos = j['insumos_bajos'] as int,
        porVencer = j['por_vencer'] as int;

  final Bloque hoy, total;
  final int insumosBajos, porVencer;
}

/// Lista de insumos (se usa en formularios de almuerzos y alimentos).
Future<List<Insumo>> cargarInsumos() async {
  final lista = await api.pedir('GET', '/insumos') as List;
  return lista.map((e) => Insumo.desde(e as Map<String, dynamic>)).toList();
}

/// Mensaje técnico-friendly para errores que no vienen del servidor.
String mensajeError(Object e) => e is ErrorTienda ? e.mensaje : 'Ocurrió un error inesperado.';
