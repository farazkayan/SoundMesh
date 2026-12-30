// COMPATIBILITY LAYER: Provides legacy state_model.dart interface
// backed by this project's Riverpod providers.

import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'dart:developer' as developer;

import '../application/providers/room_lifecycle_provider.dart';
import '../application/providers/create_room_flow_provider.dart';
import '../application/providers/join_room_flow_provider.dart';
import '../application/providers/sync_provider.dart';
import '../application/repositories/network_repository.dart';
import '../application/room/room_lifecycle.dart';
import '../application/synchronization/sync_state.dart';

/// Conceptual lifecycle states for the SoundMesh application UI.
/// Mirrors legacy SMAppState exactly.
enum SMAppState {
  idle,
  creatingRoom,
  joiningRoom,
  roomReady,
  preparing,
  ready,
  playing,
  paused,
  stopping,
  error,
}

/// Conceptual synchronization status.
enum SMSyncStatus {
  synchronized,
  calibrating,
  preparing,
  degraded,
  resynchronizing,
  connectionLost,
  unknown,
}

/// Synchronization information suitable for application-level display.
class SyncInfo {
  const SyncInfo({
    required this.syncState,
    this.offsetMs,
    this.driftMsPerSecond,
    this.confidence,
  });

  final SMSyncStatus syncState;
  final double? offsetMs;
  final double? driftMsPerSecond;
  final double? confidence;

  SyncInfo copyWith({
    SMSyncStatus? syncState,
    double? offsetMs,
    double? driftMsPerSecond,
    double? confidence,
  }) {
    return SyncInfo(
      syncState: syncState ?? this.syncState,
      offsetMs: offsetMs ?? this.offsetMs,
      driftMsPerSecond: driftMsPerSecond ?? this.driftMsPerSecond,
      confidence: confidence ?? this.confidence,
    );
  }

  @override
  String toString() => 'SyncInfo(state: $syncState, offsetMs: $offsetMs, '
      'driftMsPerSecond: $driftMsPerSecond, confidence: $confidence)';
}

/// The high-level application state exposed to the UI.
/// Matches legacy ApplicationState exactly.
class ApplicationState {
  const ApplicationState({
    required this.state,
    this.message,
    this.isHost,
    this.roomId,
    this.joinCode,
    this.sync,
    this.isReconnecting = false,
  });

  /// The host connection dropped and is being re-established.
  final bool isReconnecting;
  final SMAppState state;
  final String? message;
  final bool? isHost;
  final String? roomId;
  final String? joinCode;
  final SyncInfo? sync;

  ApplicationState copyWith({
    SMAppState? state,
    String? message,
    bool? isHost,
    String? roomId,
    String? joinCode,
    SyncInfo? sync,
  }) {
    return ApplicationState(
      state: state ?? this.state,
      message: message ?? this.message,
      isHost: isHost ?? this.isHost,
      roomId: roomId ?? this.roomId,
      joinCode: joinCode ?? this.joinCode,
      sync: sync ?? this.sync,
      isReconnecting: isReconnecting,
    );
  }

  @override
  String toString() => 'ApplicationState(state: $state, message: $message, '
      'isHost: $isHost, roomId: $roomId, joinCode: $joinCode, '
      'sync: $sync)';
}

/// Maps backend RoomLifecycleState to legacy SMAppState.
SMAppState mapLifecycleState(RoomLifecycleState lifecycleState, CreateRoomFlowStatus? createStatus, JoinRoomFlowStatus? joinStatus, Object? screenState, {RoomRole? role, bool hostEndedRoom = false}) {
  // Check for error first
  if (createStatus == CreateRoomFlowStatus.failed) return SMAppState.error;
  if (joinStatus == JoinRoomFlowStatus.failed) return SMAppState.error;

  // Check creating/joining states
  if (createStatus == CreateRoomFlowStatus.creating) return SMAppState.creatingRoom;
  if (createStatus == CreateRoomFlowStatus.hosting) return SMAppState.creatingRoom;
  if (createStatus == CreateRoomFlowStatus.listening) return SMAppState.roomReady;
  // Someone is joining; the host keeps its room controls meanwhile.
  if (createStatus == CreateRoomFlowStatus.handshaking) return SMAppState.roomReady;
  if (createStatus == CreateRoomFlowStatus.ready) return SMAppState.ready;

  if (joinStatus == JoinRoomFlowStatus.connecting) return SMAppState.joiningRoom;
  if (joinStatus == JoinRoomFlowStatus.handshaking) return SMAppState.preparing;
  if (joinStatus == JoinRoomFlowStatus.ready) return SMAppState.ready;

  // Map room lifecycle states - only if no create/join status is active
  // This prevents race condition where lifecycle says discoverable but create flow hasn't generated code yet
  SMAppState result;
  switch (lifecycleState) {
    case RoomLifecycleState.created:
      result = SMAppState.idle;
      break;
    case RoomLifecycleState.discoverable:
      // Only show roomReady if create flow has generated the code (listening status)
      if (createStatus == CreateRoomFlowStatus.listening) {
        result = SMAppState.roomReady;
      } else {
        result = SMAppState.creatingRoom;
      }
      break;
    case RoomLifecycleState.joining:
      result = SMAppState.joiningRoom;
      break;
    case RoomLifecycleState.ready:
      result = SMAppState.ready;
      break;
    case RoomLifecycleState.closed:
      // Failures are reported by the create/join flows above. With both idle,
      // the room is simply over, unless the host ended it under a participant
      // (shown by _HostEndedRoomModal).
      result = hostEndedRoom && role == RoomRole.participant
          ? SMAppState.error
          : SMAppState.idle;
      break;
  }

  if (kDebugMode) {
    developer.log(
      '_mapLifecycleState: lifecycle=${lifecycleState.name} '
      'createStatus=${createStatus?.name} '
      'joinStatus=${joinStatus?.name} '
      'role=${role?.name} '
      'hostEndedRoom=$hostEndedRoom'
      '→ mapped=$result',
      name: 'SoundMesh.StateMapping',
    );
  }

  return result;
}

SMSyncStatus _mapSyncStatus(SyncState state) => switch (state) {
      SyncState.synchronized => SMSyncStatus.synchronized,
      SyncState.synchronizing => SMSyncStatus.calibrating,
      SyncState.degraded => SMSyncStatus.degraded,
      SyncState.unsynchronized => SMSyncStatus.unknown,
    };

/// Provider that exposes legacy ApplicationState interface
/// backed by this project's Riverpod providers.
final applicationStateProvider = Provider<ApplicationState>((ref) {
  final lifecycleState = ref.watch(roomLifecycleProvider);
  final createState = ref.watch(createRoomFlowProvider);
  final joinState = ref.watch(joinRoomFlowProvider);

  if (kDebugMode) {
    developer.log(
      'ApplicationState: Rebuild | '
      'lifecycle: ${lifecycleState.lifecycleState.name} | '
      'role: ${lifecycleState.role.name} | '
      'hostEndedRoom: ${lifecycleState.hostEndedRoom} | '
      'createStatus: ${createState.status.name} | '
      'joinCode: ${createState.joinCode ?? "null"} | '
      'roomId: ${lifecycleState.roomId ?? "null"}',
      name: 'SoundMesh.ApplicationState',
    );
  }

  final mappedState = mapLifecycleState(
    lifecycleState.lifecycleState,
    createState.status,
    joinState.status,
    null, // screenState no longer used
    role: lifecycleState.role,
    hostEndedRoom: lifecycleState.hostEndedRoom,
  );

  final isHost = lifecycleState.role == RoomRole.host;
  final sync = ref.watch(syncStatusProvider.select((s) => s.state));

  // For participants, get joinCode from joinRoomFlowProvider; for hosts, from createRoomFlowProvider
  final joinCode = isHost ? createState.joinCode : joinState.joinCode;

  return ApplicationState(
    state: mappedState,
    message: createState.errorMessage ?? joinState.errorMessage ?? lifecycleState.errorMessage,
    isHost: isHost,
    roomId: lifecycleState.roomId,
    joinCode: joinCode,
    isReconnecting: joinState.connectionState == NetworkConnectionState.reconnecting,
    sync: SyncInfo(
      syncState: _mapSyncStatus(sync),
    ),
  );
});

/// Granular providers for [ApplicationState] fields to avoid unnecessary rebuilds.
/// Use these with [ref.watch(provider.select(...))] in widgets that only need specific fields.
final appStateProvider = Provider<SMAppState>((ref) {
  return ref.watch(applicationStateProvider).state;
});

final appMessageProvider = Provider<String?>((ref) {
  return ref.watch(applicationStateProvider).message;
});

final appIsHostProvider = Provider<bool>((ref) {
  return ref.watch(applicationStateProvider).isHost ?? false;
});

final appRoomIdProvider = Provider<String?>((ref) {
  return ref.watch(applicationStateProvider).roomId;
});

final appJoinCodeProvider = Provider<String?>((ref) {
  return ref.watch(applicationStateProvider).joinCode;
});

final appSyncProvider = Provider<SyncInfo?>((ref) {
  return ref.watch(applicationStateProvider).sync;
});