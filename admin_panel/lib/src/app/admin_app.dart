import 'dart:async';

import 'package:flutter/material.dart';

import '../core/admin_api_client.dart';
import '../core/app_state.dart';
import '../core/http_transport.dart';
import '../core/terminal_device_service.dart';
import '../features/admin_v21/admin_v21_shell.dart';
import '../features/admin_v21/admin_v21_theme.dart';
import '../features/auth/data/auth_repository.dart';
import '../features/auth/presentation/login_page.dart';
import '../features/reports/data/report_repository.dart';

/// OpenDine 正式版管理端入口（WI-139：去除全部调试期 JSON 面板与调试控制台，落地商业化管理壳层）。
class AdminPanelFlutterApp extends StatefulWidget {
  const AdminPanelFlutterApp({super.key, this.transport});

  final HttpTransport? transport;

  @override
  State<AdminPanelFlutterApp> createState() => _AdminPanelFlutterAppState();
}

class _AdminPanelFlutterAppState extends State<AdminPanelFlutterApp> {
  final AppState appState = AppState();
  late final HttpTransport transport =
      widget.transport ?? createHttpTransport();
  ThemeMode _themeMode = ThemeMode.light;

  @override
  void initState() {
    super.initState();
    unawaited(TerminalDeviceService.instance.getOrInitializeTerminalId());
  }

  AdminApiClient _client() {
    return AdminApiClient(
      baseUrl: appState.baseUrl,
      transport: transport,
      token: appState.token,
      shopId: appState.currentShopId,
      terminalId: TerminalDeviceService.instance.currentTerminalId,
      onPermissionChanged: () {
        if (mounted && appState.isAuthenticated) {
          appState.logout();
        }
      },
      onSessionTerminated: () {
        if (mounted && appState.isAuthenticated) {
          appState.logout();
        }
      },
    );
  }

  void _toggleTheme() {
    setState(() {
      _themeMode =
          _themeMode == ThemeMode.dark ? ThemeMode.light : ThemeMode.dark;
    });
  }

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'OpenDine管理后台',
      debugShowCheckedModeBanner: false,
      themeMode: _themeMode,
      theme: V21Colors.buildTheme(Brightness.light),
      darkTheme: V21Colors.buildTheme(Brightness.dark),
      home: AnimatedBuilder(
        animation: appState,
        builder: (context, _) {
          final client = _client();
          if (!appState.isAuthenticated) {
            return LoginPage(
              appState: appState,
              repository: AuthRepository(client),
              themeMode: _themeMode,
              onToggleTheme: _toggleTheme,
            );
          }
          final reportRepository = ReportRepository(client);
          return AdminV21Shell(
            appState: appState,
            client: client,
            reportRepository: reportRepository,
            themeMode: _themeMode,
            onToggleTheme: _toggleTheme,
          );
        },
      ),
    );
  }
}
