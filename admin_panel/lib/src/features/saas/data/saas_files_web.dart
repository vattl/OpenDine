// use existing Flutter web platform API for a local file download.
// ignore_for_file: deprecated_member_use, avoid_web_libraries_in_flutter
import 'dart:html' as html;
import 'dart:typed_data';

Future<bool> saveSaasFile(String name, Uint8List bytes) async {
  final url = html.Url.createObjectUrlFromBlob(
    html.Blob([bytes], 'application/json'),
  );
  final anchor = html.AnchorElement(href: url)..download = name;
  html.document.body?.append(anchor);
  anchor.click();
  anchor.remove();
  await Future<void>.delayed(const Duration(milliseconds: 100));
  html.Url.revokeObjectUrl(url);
  return true;
}
