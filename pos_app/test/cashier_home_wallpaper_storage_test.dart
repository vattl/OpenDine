import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pos_app/src/features/auth/data/cashier_account_storage.dart';
import 'package:pos_app/src/features/cashier_shell/presentation/cashier_home_wallpaper_storage.dart';

void main() {
  group('CashierHomeWallpaperStorage', () {
    test('returns default mist config when storage is empty and adapts to dark mode', () async {
      final kv = MemoryAccountKeyValueStorage();
      final storage = CashierHomeWallpaperStorage(kv);

      final config = await storage.load();
      expect(config.preset, CashierHomeWallpaperPreset.mist);
      expect(config.hasCustomImage, isFalse);
      expect(config.explicitSelection, isFalse);
      expect(
        config.effectivePresetFor(Brightness.light),
        CashierHomeWallpaperPreset.mist,
      );
      expect(
        config.effectivePresetFor(Brightness.dark),
        CashierHomeWallpaperPreset.obsidian,
      );

      // Non-explicit dark default also adapts back to mist when theme is light
      const darkDefault = CashierHomeWallpaperConfig(
        preset: CashierHomeWallpaperPreset.obsidian,
        explicitSelection: false,
      );
      expect(
        darkDefault.effectivePresetFor(Brightness.light),
        CashierHomeWallpaperPreset.mist,
      );
      expect(
        darkDefault.effectivePresetFor(Brightness.dark),
        CashierHomeWallpaperPreset.obsidian,
      );
    });

    test('persists and reloads explicit preset selections cleanly', () async {
      final kv = MemoryAccountKeyValueStorage();
      final storage = CashierHomeWallpaperStorage(kv);

      const saved = CashierHomeWallpaperConfig(
        preset: CashierHomeWallpaperPreset.brandPhoto,
        explicitSelection: true,
      );
      await storage.save(saved);

      final loaded = await storage.load();
      expect(loaded, saved);
      expect(loaded.preset, CashierHomeWallpaperPreset.brandPhoto);
      expect(loaded.preset.displayName, '炭火暖暗');
      expect(loaded.preset.isDarkBackdrop, isTrue);
      expect(
        loaded.effectivePresetFor(Brightness.light),
        CashierHomeWallpaperPreset.brandPhoto,
      );
    });

    test('picks, copies, and persists custom local wallpaper image', () async {
      final kv = MemoryAccountKeyValueStorage();
      final storage = CashierHomeWallpaperStorage(kv);
      final tempDir = await Directory.systemTemp.createTemp('wi140_wp_test_');
      addTearDown(() async {
        if (await tempDir.exists()) {
          await tempDir.delete(recursive: true);
        }
      });

      final sourceFile = File('${tempDir.path}/store_bg.png');
      await sourceFile.writeAsBytes(const <int>[137, 80, 78, 71, 13, 10, 26, 10]);

      final supportDir = Directory('${tempDir.path}/support');
      final picked = await storage.pickAndPersistCustomImage(
        picker: () async => sourceFile.path,
        supportDirProvider: () async => supportDir,
      );

      expect(picked, isNotNull);
      expect(picked!.hasCustomImage, isTrue);
      expect(File(picked.customImagePath!).existsSync(), isTrue);
      expect(picked.customImagePath!.contains('pos_home_wallpaper_'), isTrue);

      final reloaded = await storage.load();
      expect(reloaded.customImagePath, picked.customImagePath);
      expect(reloaded.hasCustomImage, isTrue);
    });

    test('falls back gracefully to mist when persisted custom image file is deleted', () async {
      final kv = MemoryAccountKeyValueStorage();
      final storage = CashierHomeWallpaperStorage(kv);
      await kv.write(
        CashierHomeWallpaperStorage.storageKey,
        jsonEncode({
          'preset': 'brand-photo',
          'customImagePath': 'C:/nonexistent/wi140_deleted_wallpaper.png',
          'explicitSelection': true,
        }),
      );

      final loaded = await storage.load();
      expect(loaded.preset, CashierHomeWallpaperPreset.mist);
      expect(loaded.hasCustomImage, isFalse);
    });

    test('handles canceled picker and reset safely', () async {
      final kv = MemoryAccountKeyValueStorage();
      final storage = CashierHomeWallpaperStorage(kv);

      await storage.save(
        const CashierHomeWallpaperConfig(
          preset: CashierHomeWallpaperPreset.coastal,
          explicitSelection: true,
        ),
      );
      final canceled = await storage.pickAndPersistCustomImage(
        picker: () async => null,
      );
      expect(canceled, isNull);
      expect((await storage.load()).preset, CashierHomeWallpaperPreset.coastal);

      final afterReset = await storage.reset();
      expect(afterReset.preset, CashierHomeWallpaperPreset.mist);
      expect(afterReset.explicitSelection, isFalse);
      expect(await kv.read(CashierHomeWallpaperStorage.storageKey), isNull);
    });

    test('rejects 0-byte images and cleans up old managed wallpaper files on replace and reset', () async {
      final kv = MemoryAccountKeyValueStorage();
      final storage = CashierHomeWallpaperStorage(kv);
      final tempDir = await Directory.systemTemp.createTemp('wi140_wp_hygiene_');
      addTearDown(() async {
        if (await tempDir.exists()) {
          await tempDir.delete(recursive: true);
        }
      });

      final supportDir = Directory('${tempDir.path}/support');
      final emptyFile = File('${tempDir.path}/empty.png');
      await emptyFile.writeAsBytes(const <int>[]);

      // 0-byte file must be rejected cleanly
      final rejected = await storage.pickAndPersistCustomImage(
        picker: () async => emptyFile.path,
        supportDirProvider: () async => supportDir,
      );
      expect(rejected, isNull);
      expect(await kv.read(CashierHomeWallpaperStorage.storageKey), isNull);

      // Persist first managed wallpaper
      final firstSource = File('${tempDir.path}/first.png');
      await firstSource.writeAsBytes(const <int>[137, 80, 78, 71, 1, 2, 3, 4]);
      final first = await storage.pickAndPersistCustomImage(
        picker: () async => firstSource.path,
        supportDirProvider: () async => supportDir,
      );
      expect(first, isNotNull);
      final firstManaged = File(first!.customImagePath!);
      expect(firstManaged.existsSync(), isTrue);

      // Replacing with a second image deletes the old managed copy (keeps user source intact)
      final secondSource = File('${tempDir.path}/second.png');
      await secondSource.writeAsBytes(const <int>[137, 80, 78, 71, 5, 6, 7, 8]);
      final second = await storage.pickAndPersistCustomImage(
        picker: () async => secondSource.path,
        supportDirProvider: () async => supportDir,
      );
      expect(second, isNotNull);
      final secondManaged = File(second!.customImagePath!);
      expect(secondManaged.path, isNot(firstManaged.path));
      expect(secondManaged.existsSync(), isTrue);
      expect(firstManaged.existsSync(), isFalse);
      expect(firstSource.existsSync(), isTrue);

      // Reset deletes the active managed copy cleanly
      await storage.reset();
      expect(secondManaged.existsSync(), isFalse);
      expect(secondSource.existsSync(), isTrue);
    });
  });
}
