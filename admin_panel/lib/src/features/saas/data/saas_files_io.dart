import 'dart:io';
import 'dart:typed_data';

import 'package:file_picker/file_picker.dart';

Future<bool> saveSaasFile(String name, Uint8List bytes) async {
  final mobile = Platform.isAndroid || Platform.isIOS;
  final path = await FilePicker.platform.saveFile(
    dialogTitle: '保存租户数据',
    fileName: name,
    type: FileType.custom,
    allowedExtensions: const ['json'],
    bytes: mobile ? bytes : null,
    lockParentWindow: true,
  );
  if (path == null) return false;
  if (!mobile) {
    await File(path).writeAsBytes(bytes, flush: true);
  }
  return true;
}
