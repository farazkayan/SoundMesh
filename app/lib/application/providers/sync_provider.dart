import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:soundmesh/src/soundmesh_messages.g.dart';
import '../synchronization/sync_state.dart';

/// Clock measurement and scheduling run natively, where timing is reliable.
/// This only mirrors their state for the UI.
class SyncStatusNotifier extends StateNotifier<SyncStatus> implements SyncFlutterApi {
  SyncStatusNotifier() : super(SyncStatus.unsynchronized) {
    SyncFlutterApi.setUp(this);
  }

  @override
  void onSyncStatusChanged(SyncStatusUpdate status) {
    state = SyncStatus(
      state: SyncStateX.fromWireValue(status.state),
      offsetMs: status.offsetMs,
      rttMs: status.rttMs,
      uncertaintyMs: status.uncertaintyMs,
      playoutErrorMs: status.playoutErrorMs,
      sampleCount: status.sampleCount,
      generation: status.generation,
    );
  }

  void reset() => state = SyncStatus.unsynchronized;

  @override
  void dispose() {
    SyncFlutterApi.setUp(null);
    super.dispose();
  }
}

final syncStatusProvider =
    StateNotifierProvider<SyncStatusNotifier, SyncStatus>((ref) => SyncStatusNotifier());
