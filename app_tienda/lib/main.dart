import 'package:flutter/material.dart';

import 'pantallas/alimentos.dart';
import 'pantallas/almuerzos.dart';
import 'pantallas/insumos.dart';
import 'pantallas/pedidos.dart';
import 'pantallas/resumen.dart';
import 'servicios.dart';
import 'widgets.dart';

void main() {
  estado.iniciar(); // empieza a escuchar cambios en tiempo real
  runApp(const TiendaApp());
}

class TiendaApp extends StatelessWidget {
  const TiendaApp({super.key});

  @override
  Widget build(BuildContext context) {
    const verde = Color(0xFF0B6E4F);
    return MaterialApp(
      title: 'Mi Tienda',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        useMaterial3: true,
        colorScheme: ColorScheme.fromSeed(seedColor: verde, brightness: Brightness.light),
        scaffoldBackgroundColor: const Color(0xFFF7F5EE),
        appBarTheme: const AppBarTheme(centerTitle: false, toolbarHeight: 68, titleTextStyle: TextStyle(fontSize: 24, fontWeight: FontWeight.bold)),
        cardTheme: const CardThemeData(color: Colors.white, surfaceTintColor: Colors.transparent),
        filledButtonTheme: FilledButtonThemeData(
          style: FilledButton.styleFrom(minimumSize: const Size(64, 56), textStyle: const TextStyle(fontSize: 18)),
        ),
        outlinedButtonTheme: OutlinedButtonThemeData(
          style: OutlinedButton.styleFrom(minimumSize: const Size(64, 56), textStyle: const TextStyle(fontSize: 18)),
        ),
        navigationBarTheme: const NavigationBarThemeData(labelTextStyle: WidgetStatePropertyAll(TextStyle(fontSize: 14, fontWeight: FontWeight.w600))),
        textTheme: const TextTheme(bodyLarge: TextStyle(fontSize: 18), bodyMedium: TextStyle(fontSize: 17)),
        visualDensity: VisualDensity.standard,
      ),
      home: const Inicio(),
    );
  }
}

class Inicio extends StatefulWidget {
  const Inicio({super.key});

  @override
  State<Inicio> createState() => _InicioState();
}

class _InicioState extends State<Inicio> {
  int _indice = 0;

  static const _secciones = [
    (titulo: 'Resumen', icono: Icons.insights, pantalla: ResumenScreen()),
    (titulo: 'Almuerzos', icono: Icons.restaurant_menu, pantalla: AlmuerzosScreen()),
    (titulo: 'Pedidos', icono: Icons.receipt_long, pantalla: PedidosScreen()),
    (titulo: 'Insumos', icono: Icons.inventory_2, pantalla: InsumosScreen()),
    (titulo: 'Alimentos', icono: Icons.eco, pantalla: AlimentosScreen()),
  ];

  Future<void> _configurar() async {
    final controlador = TextEditingController(text: estado.url);
    final nueva = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Dirección del servidor', style: TextStyle(fontSize: 22)),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(
              'En el celular use la IP de la computadora, por ejemplo http://192.168.1.20:8000',
              style: TextStyle(fontSize: 17),
            ),
            const SizedBox(height: 12),
            TextField(
              controller: controlador,
              keyboardType: TextInputType.url,
              decoration: const InputDecoration(labelText: 'Dirección', border: OutlineInputBorder()),
            ),
          ],
        ),
        actions: [
          OutlinedButton(onPressed: () => Navigator.pop(ctx), child: const Text('Cancelar')),
          FilledButton(onPressed: () => Navigator.pop(ctx, controlador.text), child: const Text('Guardar')),
        ],
      ),
    );
    controlador.dispose();
    if (nueva != null && nueva.trim().isNotEmpty) estado.cambiarUrl(nueva);
  }

  @override
  Widget build(BuildContext context) {
    final sec = _secciones[_indice];
    return Scaffold(
      appBar: AppBar(
        title: Text(sec.titulo),
        actions: [
          ListenableBuilder(
            listenable: estado,
            builder: (_, _) => Padding(
              padding: const EdgeInsets.symmetric(horizontal: 8),
              child: Chip(
                avatar: Icon(estado.conectado ? Icons.wifi : Icons.wifi_off,
                    size: 20, color: estado.conectado ? Colors.green.shade800 : colorPeligro),
                label: Text(estado.conectado ? 'En vivo' : 'Sin conexión', style: const TextStyle(fontSize: 16)),
              ),
            ),
          ),
          IconButton(
            tooltip: 'Dirección del servidor',
            iconSize: 28,
            onPressed: _configurar,
            icon: const Icon(Icons.settings),
          ),
        ],
      ),
      body: IndexedStack(
        index: _indice,
        children: [for (final s in _secciones) s.pantalla],
      ),
      bottomNavigationBar: NavigationBar(
        selectedIndex: _indice,
        onDestinationSelected: (i) => setState(() => _indice = i),
        labelBehavior: NavigationDestinationLabelBehavior.alwaysShow,
        destinations: [
          for (final s in _secciones) NavigationDestination(icon: Icon(s.icono), label: s.titulo),
        ],
      ),
    );
  }
}
