import 'dart:io';

import 'package:admin_panel_flutter/src/core/http_transport_io.dart';
import 'package:flutter_test/flutter_test.dart';

class _DeadProxyHttpOverrides extends HttpOverrides {
  @override
  String findProxyFromEnvironment(Uri url, Map<String, String>? environment) {
    return super.findProxyFromEnvironment(url, const {
      'HTTP_PROXY': 'http://127.0.0.1:1',
      'HTTPS_PROXY': 'http://127.0.0.1:1',
    });
  }
}

void main() {
  const proxyEnv = {
    'HTTP_PROXY': 'http://127.0.0.1:17891',
    'HTTPS_PROXY': 'http://127.0.0.1:17891',
  };

  group('isLoopbackHost', () {
    test('identifies RFC loopback hostnames and addresses', () {
      const loopbackHosts = [
        '127.0.0.1',
        '127.1.2.3',
        'localhost',
        'LOCALHOST',
        'localhost.',
        'app.localhost',
        '::1',
        '[::1]',
        '::ffff:127.0.0.1',
        '[::ffff:127.0.0.1]',
        '  localhost.  ',
      ];
      for (final host in loopbackHosts) {
        expect(
          isLoopbackHost(host),
          isTrue,
          reason: 'Expected loopback: $host',
        );
      }
    });

    test('rejects non-loopback and lookalike hosts', () {
      const nonLoopbackHosts = [
        '',
        '   ',
        '.',
        '.localhost',
        'evil-localhost',
        'api.opendine.example.com',
        '127.0.0.1.evil.example',
        'localhost.evil.example',
        '10.0.0.1',
        '192.168.1.1',
        '::ffff:10.0.0.1',
      ];
      for (final host in nonLoopbackHosts) {
        expect(
          isLoopbackHost(host),
          isFalse,
          reason: 'Expected non-loopback: $host',
        );
      }
    });
  });

  group('resolveProxyForUri', () {
    test('returns DIRECT for all loopback variants even without NO_PROXY', () {
      final loopbackUris = [
        Uri.parse('http://127.0.0.1:28081/adminLogin'),
        Uri.parse('http://127.1.2.3:8080/ping'),
        Uri.parse('http://localhost:28081/adminLogin'),
        Uri.parse('http://LOCALHOST:28081/adminLogin'),
        Uri.parse('http://localhost.:28081/adminLogin'),
        Uri.parse('http://app.localhost:28081/adminLogin'),
        Uri.parse('http://[::1]:28081/adminLogin'),
        Uri.parse('http://[::ffff:127.0.0.1]:28081/adminLogin'),
      ];
      for (final uri in loopbackUris) {
        expect(
          resolveProxyForUri(uri, environment: proxyEnv),
          'DIRECT',
          reason: 'Expected DIRECT for $uri',
        );
      }
    });

    test('delegates non-loopback and lookalike hosts to environment proxy', () {
      final proxiedUris = [
        Uri.parse('https://api.opendine.example.com/adminLogin'),
        Uri.parse('https://127.0.0.1.evil.example/api'),
        Uri.parse('https://localhost.evil.example/api'),
      ];
      for (final uri in proxiedUris) {
        expect(
          resolveProxyForUri(uri, environment: proxyEnv),
          'PROXY 127.0.0.1:17891',
          reason: 'Expected proxy for $uri',
        );
      }
    });
  });

  test(
    'IoHttpTransport connects directly to loopback server despite HTTP_PROXY',
    () async {
      final previousOverrides = HttpOverrides.current;
      HttpOverrides.global = _DeadProxyHttpOverrides();
      addTearDown(() => HttpOverrides.global = previousOverrides);

      final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      addTearDown(() => server.close(force: true));
      server.listen((request) async {
        request.response.headers.set(HttpHeaders.connectionHeader, 'close');
        request.response
          ..statusCode = HttpStatus.ok
          ..write('ok');
        await request.response.close();
      });

      final transport = IoHttpTransport();
      final response = await transport.send(
        method: 'GET',
        uri: Uri.parse('http://127.0.0.1:${server.port}/ping'),
        headers: const {},
      );

      expect(response.statusCode, HttpStatus.ok);
      expect(response.body, 'ok');

      final explicitEnvTransport = IoHttpTransport(
        environment: const {
          'HTTP_PROXY': 'http://127.0.0.1:1',
          'HTTPS_PROXY': 'http://127.0.0.1:1',
        },
      );
      final explicitEnvResponse = await explicitEnvTransport.send(
        method: 'GET',
        uri: Uri.parse('http://127.0.0.1:${server.port}/ping'),
        headers: const {},
      );

      expect(explicitEnvResponse.statusCode, HttpStatus.ok);
      expect(explicitEnvResponse.body, 'ok');
    },
  );
}
