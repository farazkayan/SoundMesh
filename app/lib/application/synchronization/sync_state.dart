/// How closely a device follows the room's shared timeline.
enum SyncState {
  unsynchronized('UNSYNCHRONIZED'),
  synchronizing('SYNCHRONIZING'),
  synchronized('SYNCHRONIZED'),
  degraded('DEGRADED');

  const SyncState(this.wireValue);
  final String wireValue;
}

extension SyncStateX on SyncState {
  static SyncState fromWireValue(String value) => SyncState.values.firstWhere(
        (state) => state.wireValue == value,
        orElse: () => SyncState.unsynchronized,
      );
}

/// Measured and reported by the native sync engine; Dart only displays it.
class SyncStatus {
  const SyncStatus({
    required this.state,
    this.offsetMs,
    this.rttMs,
    this.uncertaintyMs,
    this.playoutErrorMs,
    this.sampleCount = 0,
    this.generation = 0,
  });

  static const unsynchronized = SyncStatus(state: SyncState.unsynchronized);

  final SyncState state;

  /// Host clock minus this device's clock.
  final double? offsetMs;
  final double? rttMs;
  final double? uncertaintyMs;

  /// How far playback is from its target; positive is late. Null while nothing
  /// is playing or playback is not aligned yet.
  final double? playoutErrorMs;
  final int sampleCount;
  final int generation;

  bool get isPlayingInSync => playoutErrorMs != null && state != SyncState.unsynchronized;
}
