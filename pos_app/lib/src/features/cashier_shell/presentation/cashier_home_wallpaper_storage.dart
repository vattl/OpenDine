import 'dart:convert';
import 'dart:io';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/foundation.dart';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

import '../../auth/data/cashier_account_storage.dart';

enum CashierHomeWallpaperPreset {
  mist('mist', '极简浅灰', isDarkBackdrop: false),
  ivory('ivory', '暖阳米瓷', isDarkBackdrop: false),
  coastal('coastal', '海盐青岚', isDarkBackdrop: false),
  brandPhoto('brand-photo', '炭火暖暗', isDarkBackdrop: true),
  obsidian('obsidian', '深空曜石', isDarkBackdrop: true);

  const CashierHomeWallpaperPreset(
    this.storageKey,
    this.displayName, {
    required this.isDarkBackdrop,
  });

  final String storageKey;
  final String displayName;
  final bool isDarkBackdrop;

  static CashierHomeWallpaperPreset fromStorageKey(String? raw) {
    final normalized = raw?.trim().toLowerCase() ?? '';
    return switch (normalized) {
      'mist' => CashierHomeWallpaperPreset.mist,
      'ivory' => CashierHomeWallpaperPreset.ivory,
      'coastal' => CashierHomeWallpaperPreset.coastal,
      'brand-photo' || 'brandphoto' => CashierHomeWallpaperPreset.brandPhoto,
      'obsidian' => CashierHomeWallpaperPreset.obsidian,
      _ => CashierHomeWallpaperPreset.mist,
    };
  }
}

@immutable
class CashierHomeWallpaperConfig {
  const CashierHomeWallpaperConfig({
    this.preset = CashierHomeWallpaperPreset.mist,
    this.customImagePath,
    this.explicitSelection = false,
  });

  factory CashierHomeWallpaperConfig.fromJson(Map<String, Object?> json) {
    final rawPath = json['customImagePath']?.toString().trim();
    final cleanPath = (rawPath == null || rawPath.isEmpty) ? null : rawPath;
    return CashierHomeWallpaperConfig(
      preset: CashierHomeWallpaperPreset.fromStorageKey(
        json['preset']?.toString(),
      ),
      customImagePath: cleanPath,
      explicitSelection: json['explicitSelection'] == true || cleanPath != null,
    );
  }

  final CashierHomeWallpaperPreset preset;
  final String? customImagePath;
  final bool explicitSelection;

  bool get hasCustomImage =>
      customImagePath != null && customImagePath!.trim().isNotEmpty;

  /// Resolves the active backdrop preset for the given theme brightness.
  /// When the user has not explicitly pinned a custom wallpaper, the backdrop
  /// follows the active theme brightness (`obsidian` in dark mode, `mist` in
  /// light mode) so contrast stays clean.
  CashierHomeWallpaperPreset effectivePresetFor(Brightness brightness) {
    if (!explicitSelection && !hasCustomImage) {
      return brightness == Brightness.dark
          ? CashierHomeWallpaperPreset.obsidian
          : CashierHomeWallpaperPreset.mist;
    }
    return preset;
  }

  Map<String, Object?> toJson() => {
    'preset': preset.storageKey,
    if (hasCustomImage) 'customImagePath': customImagePath,
    'explicitSelection': explicitSelection,
  };

  @override
  bool operator ==(Object other) {
    if (identical(this, other)) return true;
    return other is CashierHomeWallpaperConfig &&
        other.preset == preset &&
        other.customImagePath == customImagePath &&
        other.explicitSelection == explicitSelection;
  }

  @override
  int get hashCode => Object.hash(preset, customImagePath, explicitSelection);
}

typedef WallpaperImagePicker = Future<String?> Function();
typedef WallpaperDirectoryProvider = Future<Directory> Function();

class CashierHomeWallpaperStorage {
  CashierHomeWallpaperStorage([AccountKeyValueStorage? storage])
    : _storage = storage ?? SecureAccountKeyValueStorage();

  static const storageKey = 'cashier_home_wallpaper_v1';
  static const _managedImagePrefix = 'pos_home_wallpaper_';
  static int _copyCounter = 0;

  final AccountKeyValueStorage _storage;

  Future<CashierHomeWallpaperConfig> load() async {
    try {
      final raw = await _storage.read(storageKey);
      if (raw == null || raw.trim().isEmpty) {
        return const CashierHomeWallpaperConfig();
      }
      final decoded = jsonDecode(raw);
      if (decoded is! Map) {
        return const CashierHomeWallpaperConfig();
      }
      final config = CashierHomeWallpaperConfig.fromJson(
        decoded.cast<String, Object?>(),
      );
      if (config.hasCustomImage) {
        final exists = _fileExistsSafely(config.customImagePath!);
        if (!exists) {
          return const CashierHomeWallpaperConfig(
            preset: CashierHomeWallpaperPreset.mist,
          );
        }
      }
      return config;
    } catch (_) {
      return const CashierHomeWallpaperConfig();
    }
  }

  Future<void> save(CashierHomeWallpaperConfig config) async {
    try {
      final previousPath = await _readStoredCustomImagePath();
      await _storage.write(storageKey, jsonEncode(config.toJson()));
      await _deleteManagedFileSafely(
        previousPath,
        keepPath: config.customImagePath,
      );
    } catch (_) {
      // Storage failure degrades silently without blocking cashier flow.
    }
  }

  Future<CashierHomeWallpaperConfig> reset() async {
    try {
      final previousPath = await _readStoredCustomImagePath();
      await _storage.delete(storageKey);
      await _deleteManagedFileSafely(previousPath);
    } catch (_) {}
    return const CashierHomeWallpaperConfig();
  }

  Future<CashierHomeWallpaperConfig?> pickAndPersistCustomImage({
    WallpaperImagePicker? picker,
    WallpaperDirectoryProvider? supportDirProvider,
  }) async {
    try {
      final sourcePath = picker != null
          ? await picker()
          : await _pickImageWithFilePicker();
      if (sourcePath == null || sourcePath.trim().isEmpty) {
        return null;
      }
      final sourceFile = File(sourcePath.trim());
      if (!await sourceFile.exists() || await sourceFile.length() == 0) {
        return null;
      }

      final previousPath = await _readStoredCustomImagePath();
      String persistedPath = sourceFile.path;
      try {
        final dir = await (supportDirProvider?.call() ??
            getApplicationSupportDirectory());
        if (!await dir.exists()) {
          await dir.create(recursive: true);
        }
        final ext = p.extension(sourceFile.path).toLowerCase();
        final safeExt = const {'.png', '.jpg', '.jpeg', '.webp', '.bmp'}
                .contains(ext)
            ? ext
            : '.png';
        final targetPath = p.join(
          dir.path,
          '$_managedImagePrefix${DateTime.now().microsecondsSinceEpoch}_${++_copyCounter}$safeExt',
        );
        await sourceFile.copy(targetPath);
        persistedPath = targetPath;
      } catch (_) {
        // If copying to app support fails, retain validated source path.
      }

      final config = CashierHomeWallpaperConfig(
        preset: CashierHomeWallpaperPreset.brandPhoto,
        customImagePath: persistedPath,
        explicitSelection: true,
      );
      await save(config);
      await _deleteManagedFileSafely(previousPath, keepPath: persistedPath);
      return config;
    } catch (_) {
      return null;
    }
  }

  Future<String?> _readStoredCustomImagePath() async {
    try {
      final raw = await _storage.read(storageKey);
      if (raw == null || raw.trim().isEmpty) return null;
      final decoded = jsonDecode(raw);
      if (decoded is! Map) return null;
      final path = decoded['customImagePath']?.toString().trim();
      return (path == null || path.isEmpty) ? null : path;
    } catch (_) {
      return null;
    }
  }

  Future<void> _deleteManagedFileSafely(
    String? path, {
    String? keepPath,
  }) async {
    final trimmed = path?.trim();
    if (trimmed == null || trimmed.isEmpty) return;
    if (keepPath != null && trimmed == keepPath.trim()) return;
    if (!p.basename(trimmed).startsWith(_managedImagePrefix)) return;
    try {
      final file = File(trimmed);
      if (await file.exists()) {
        await file.delete();
      }
    } catch (_) {
      // Best-effort cleanup; never block wallpaper updates.
    }
  }

  Future<String?> _pickImageWithFilePicker() async {
    final result = await FilePicker.platform.pickFiles(
      type: FileType.image,
      allowMultiple: false,
    );
    return result?.files.singleOrNull?.path;
  }

  bool _fileExistsSafely(String path) {
    try {
      final file = File(path);
      return file.existsSync() && file.lengthSync() > 0;
    } catch (_) {
      return false;
    }
  }
}
