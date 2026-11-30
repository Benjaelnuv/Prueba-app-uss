import 'package:flutter/material.dart';

import '../modelos.dart';
import '../widgets.dart';

class ResumenScreen extends StatefulWidget {
  const ResumenScreen({super.key});

  @override
  State<ResumenScreen> createState() => _ResumenScreenState();
}

class _ResumenScreenState extends State<ResumenScreen> with Recargable<ResumenScreen> {
  Resumen? resumen;

  @override
  String get ruta => '/resumen';

  @override
  void procesar(dynamic json) => resumen = Resumen.desde(json as Map<String, dynamic>);

  @override
  Widget build(BuildContext context) {
    final r = resumen;
    return Cuerpo(
      cargando: cargando,
      error: error,
      reintentar: recargar,
      vacio: r == null,
      icono: Icons.insights,
      textoVacio: 'Sin datos todavía.',
      hijo: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          if (r!.insumosBajos > 0)
            Aparecer(
              child: _Alerta(
                Icons.warning_amber,
                '${r.insumosBajos} insumo(s) con poco stock',
                Colors.amber.shade100,
              ),
            ),
          if (r.porVencer > 0)
            Aparecer(
              child: _Alerta(
                Icons.event_busy,
                '${r.porVencer} producto(s) vencen en los próximos 3 días',
                Colors.red.shade100,
              ),
            ),
          Text('Hoy', style: Theme.of(context).textTheme.headlineSmall),
          const SizedBox(height: 8),
          _Metricas(bloque: r.hoy),
          const SizedBox(height: 20),
          Text('Desde siempre', style: Theme.of(context).textTheme.headlineSmall),
          const SizedBox(height: 8),
          _Metricas(bloque: r.total),
        ],
      ),
    );
  }
}

class _Metricas extends StatelessWidget {
  const _Metricas({required this.bloque});
  final Bloque bloque;

  @override
  Widget build(BuildContext context) {
    final tiles = [
      _Metrica(Icons.receipt_long, 'Ventas', '${bloque.ventas}', Colors.indigo),
      _Metrica(Icons.payments, 'Ingresos', pesos(bloque.ingresos), Colors.blue.shade800),
      _Metrica(Icons.shopping_bag, 'Costos', pesos(bloque.costos), Colors.orange.shade900),
      _Metrica(Icons.trending_up, 'Ganancia', pesos(bloque.ganancia),
          bloque.ganancia >= 0 ? Colors.green.shade800 : colorPeligro),
      _Metrica(Icons.percent, 'Margen', '${bloque.margen}%', Colors.teal.shade800),
    ];
    return Wrap(
      spacing: 12,
      runSpacing: 12,
      children: [for (final t in tiles) SizedBox(width: 165, child: Aparecer(child: t))],
    );
  }
}

class _Metrica extends StatelessWidget {
  const _Metrica(this.icono, this.titulo, this.valor, this.color);
  final IconData icono;
  final String titulo, valor;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return Card(
      color: color.withValues(alpha: 0.1),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Icon(icono, color: color, size: 30),
            const SizedBox(height: 6),
            Text(titulo, style: const TextStyle(fontSize: 17)),
            FittedBox(
              fit: BoxFit.scaleDown,
              alignment: Alignment.centerLeft,
              child: Text(valor, style: TextStyle(fontSize: 24, fontWeight: FontWeight.bold, color: color)),
            ),
          ],
        ),
      ),
    );
  }
}

class _Alerta extends StatelessWidget {
  const _Alerta(this.icono, this.texto, this.fondo);
  final IconData icono;
  final String texto;
  final Color fondo;

  @override
  Widget build(BuildContext context) {
    return Container(
      margin: const EdgeInsets.only(bottom: 12),
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(color: fondo, borderRadius: BorderRadius.circular(12)),
      child: Row(
        children: [
          Icon(icono, size: 28),
          const SizedBox(width: 10),
          Expanded(child: Text(texto, style: const TextStyle(fontSize: 19, fontWeight: FontWeight.bold))),
        ],
      ),
    );
  }
}
