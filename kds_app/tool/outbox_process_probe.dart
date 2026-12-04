import 'dart:io';
import 'package:flutter_test/flutter_test.dart';
import 'package:kds_app/core/lan_v2/kds_v2_models.dart';
import 'package:kds_app/core/storage/kds_command_outbox_store.dart';
import 'package:sqflite_common_ffi/sqflite_ffi.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  sqfliteFfiInit();
  databaseFactory = databaseFactoryFfi;
  test('durable command survives abrupt writer termination', () async {
    final directory = Directory(Platform.environment['KDS_PROBE_DIR']!);
    final marker = File('${directory.path}/committed');
    final store = await KdsCommandOutboxStore.open(
      databasePath: '${directory.path}/outbox.db',
    );
    if (Platform.environment['KDS_PROBE_MODE'] == 'writer') {
      final command = KdsV2Command(
        commandId: 'interrupted-command',
        type: KdsV2CommandType.advanceItem,
        target: const KdsV2CommandTarget(detailId: 21),
        expectedRevision: 7,
      );
      await store.save([
        KdsOutboxRecord(
          id: command.commandId,
          command: command,
          hiddenKeys: const {},
          createdAt: DateTime.now(),
          status: KdsOutboxStatus.sending,
        ),
      ], shopId: 1);
      await marker.writeAsString('$pid', flush: true);
      exit(73); // End the worker without closing the production store.
    }
    expect(int.parse(await marker.readAsString()), isNot(pid));
    expect(await store.load(expectedShopId: 2), isEmpty);
    final recovered = (await store.load(expectedShopId: 1)).single;
    expect(recovered.command.commandId, 'interrupted-command');
    expect(recovered.command.expectedRevision, 7);
    expect(recovered.status, KdsOutboxStatus.retryWait);
    expect(recovered.requiresResolution, isTrue);
    await store.close();
  });
}
