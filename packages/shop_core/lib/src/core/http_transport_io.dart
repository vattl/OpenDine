import 'dart:io';
import 'dart:convert';

import 'http_transport.dart';

HttpTransport createPlatformHttpTransport() => IoHttpTransport();

bool isLoopbackHost(String host) {
  var normalized = host.trim().toLowerCase();
  if (normalized.startsWith('[') &&
      normalized.endsWith(']') &&
      normalized.length >= 2) {
    normalized = normalized.substring(1, normalized.length - 1).trim();
  }
  while (normalized.endsWith('.')) {
    normalized = normalized.substring(0, normalized.length - 1);
  }
  if (normalized.isEmpty) {
    return false;
  }
  if (normalized == 'localhost' ||
      (normalized.endsWith('.localhost') && !normalized.startsWith('.'))) {
    return true;
  }
  final address = InternetAddress.tryParse(normalized);
  if (address == null) {
    return false;
  }
  if (address.isLoopback) {
    return true;
  }
  if (address.type == InternetAddressType.IPv6 &&
      address.rawAddress.length == 16) {
    final raw = address.rawAddress;
    var isIpv4Mapped = raw[10] == 0xff && raw[11] == 0xff;
    for (var i = 0; i < 10 && isIpv4Mapped; i++) {
      if (raw[i] != 0) {
        isIpv4Mapped = false;
      }
    }
    if (isIpv4Mapped && raw[12] == 127) {
      return true;
    }
  }
  return false;
}

String resolveProxyForUri(Uri uri, {Map<String, String>? environment}) {
  if (isLoopbackHost(uri.host)) {
    return 'DIRECT';
  }
  return HttpClient.findProxyFromEnvironment(uri, environment: environment);
}

class IoHttpTransport implements HttpTransport {
  IoHttpTransport({HttpClient? client, Map<String, String>? environment})
    : _client = client ?? HttpClient() {
    _client.findProxy = (uri) =>
        resolveProxyForUri(uri, environment: environment);
  }

  final HttpClient _client;

  @override
  Future<HttpResponseData> send({
    required String method,
    required Uri uri,
    required Map<String, String> headers,
    String? body,
  }) async {
    final request = await _client.openUrl(method, uri);
    headers.forEach(request.headers.set);
    if (body != null) {
      request.write(body);
    }
    final response = await request.close();
    final text = await response.transform(utf8.decoder).join();
    return HttpResponseData(statusCode: response.statusCode, body: text);
  }
}
