import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:soundmesh/application/providers/receive_provider.dart';
import 'package:soundmesh/application/providers/sync_provider.dart';
import 'package:soundmesh/application/synchronization/sync_state.dart';
import 'package:soundmesh/presentation/components/sync_status_chip.dart';
import 'package:soundmesh/presentation/screens/diagnostics_screen.dart';
import 'package:soundmesh/src/soundmesh_messages.g.dart';

Future<void> emit(SyncStatusUpdate update) =>
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.handlePlatformMessage(
      'dev.flutter.pigeon.soundmesh.SyncFlutterApi.onSyncStatusChanged',
      SyncFlutterApi.pigeonChannelCodec.encodeMessage([update]),
      (ByteData? _) {},
    );

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('wire values round-trip, and unknown ones are not trusted', () {
    for (final state in SyncState.values) {
      expect(SyncStateX.fromWireValue(state.wireValue), state);
    }
    expect(SyncStateX.fromWireValue('SOMETHING'), SyncState.unsynchronized);
  });

  test('the chip only claims sync when playback is measured in sync', () {
    String label(SyncStatus s, {bool host = false, bool receiving = true}) =>
        SyncStatusChip.describe(s, isHost: host, receiving: receiving).$1;
    const clockOnly = SyncStatus(state: SyncState.synchronized);
    const playing = SyncStatus(state: SyncState.synchronized, playoutErrorMs: 0.4);
    expect(label(playing, receiving: false), contains('Waiting'));
    expect(label(clockOnly), contains('Getting in sync'));
    expect(label(playing), 'Playing in sync');
    expect(label(const SyncStatus(state: SyncState.degraded), host: true), contains('ahead'));
  });

  testWidgets('native measurements reach the diagnostics screen', (tester) async {
    await tester.pumpWidget(const ProviderScope(child: MaterialApp(home: RoomDiagnosticsScreen())));
    final container = ProviderScope.containerOf(tester.element(find.byType(RoomDiagnosticsScreen)));
    expect(container.read(syncStatusProvider).state, SyncState.unsynchronized);
    expect(container.read(receiveStateProvider).state, ReceiveUiState.idle);
    await emit(SyncStatusUpdate(
      state: 'SYNCHRONIZED', offsetMs: 12, rttMs: 4.2, uncertaintyMs: 2.1,
      playoutErrorMs: -0.3, sampleCount: 20, generation: 1,
    ));
    await tester.pump();
    expect(find.text('-0.3 ms'), findsOneWidget);
    expect(container.read(syncStatusProvider).isPlayingInSync, isTrue);
  });
}
