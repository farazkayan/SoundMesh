import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:soundmesh/application/protocol.dart';
import 'package:soundmesh/application/providers/create_room_flow_provider.dart';
import 'package:soundmesh/application/providers/join_room_flow_provider.dart';
import 'package:soundmesh/application/providers/room_lifecycle_provider.dart';
import 'package:soundmesh/application/repositories/network_repository.dart';
import 'package:soundmesh/application/room/room_lifecycle.dart';
import 'package:soundmesh/presentation/state_compat.dart';
import 'package:soundmesh/src/soundmesh_messages.g.dart';

/// Stands in for the native side: records what is sent, and delivers events
/// through the same platform channels Android uses.
class FakeNative extends NetworkHostPlatform {
  final sent = <Map<String, dynamic>>[];

  @override
  Future<bool> startHosting(int port) async => true;
  @override
  Future<bool> connectToHost(String ipAddress, int port) async => true;
  @override
  Future<bool> sendProtocolMessage(String message) async {
    sent.add(jsonDecode(message) as Map<String, dynamic>);
    return true;
  }

  @override
  Future<void> disconnect() async {}
  @override
  Future<void> setHeartbeatConfig(int intervalMs, int timeoutMs) async {}
  @override
  Future<String> getLocalIpAddress() async => '192.168.1.10';

  Future<void> _emit(String method, List<Object?> arguments) async {
    await TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.handlePlatformMessage(
      'dev.flutter.pigeon.soundmesh.NetworkFlutterApi.$method',
      NetworkFlutterApi.pigeonChannelCodec.encodeMessage(arguments),
      (ByteData? _) {},
    );
    await pumpEventQueue();
  }

  Future<void> state(String state) => _emit('onConnectionStateChanged', [state]);
  Future<void> error(String code) => _emit('onConnectionError', [code, 'details']);
  Future<void> message(ProtocolMessage message) => _emit('onMessageReceived', [message.toJsonString()]);

  Iterable<Map<String, dynamic>> ofType(String type) => sent.where((m) => m['messageType'] == type);
}

const alice = '770e8400-e29b-41d4-a716-446655440000';
const bob = '880e8400-e29b-41d4-a716-446655440000';
const session = '990e8400-e29b-41d4-a716-446655440000';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  late FakeNative native;
  late NetworkRepository repo;
  late ProviderContainer container;

  void start({Duration handshake = const Duration(seconds: 10)}) {
    native = FakeNative();
    repo = NetworkRepository.test(handshake, platform: native);
    container = ProviderContainer(overrides: [networkRepositoryProvider.overrideWithValue(repo)]);
    container.listen(applicationStateProvider, (_, _) {});
    addTearDown(() {
      container.dispose();
      repo.dispose();
    });
  }

  SMAppState appState() => container.read(applicationStateProvider).state;

  ProtocolMessage hello(String id) =>
      ProtocolMessage.hello(protocolVersion: currentProtocolVersion, participantId: id);

  Future<void> host() async {
    container.read(createRoomFlowProvider.notifier).setRoomName('Test');
    await container.read(createRoomFlowProvider.notifier).createRoom();
    await native.state('connected');
  }

  Future<void> letIn(String id) async {
    await native.message(hello(id));
    await native.message(ProtocolMessage.joinRequest(participantId: id, sessionId: repo.sessionId!));
  }

  Future<void> join() async {
    final flow = container.read(joinRoomFlowProvider.notifier)..setHostIpAddress('192.168.1.20');
    await flow.joinRoom();
    await native.state('connected');
  }

  Future<void> accepted() async {
    await native.message(ProtocolMessage.welcome(
      protocolVersion: currentProtocolVersion,
      sessionId: session,
      roomId: 'room',
      hostParticipantId: alice,
    ));
    await native.message(ProtocolMessage.joinAccepted(
      sessionId: session,
      roomId: 'room',
      hostParticipantId: alice,
      participantId: repo.participantId,
    ));
  }

  group('host', () {
    test('answers each participant individually', () async {
      start();
      await host();
      await letIn(alice);
      await letIn(bob);
      List<Object?> targets(String type) =>
          native.ofType(type).map((m) => (m['payload'] as Map)['targetParticipantId']).toList();
      expect(targets('WELCOME'), [alice, bob]);
      expect(targets('JOIN_ACCEPTED'), [alice, bob]);
      expect(repo.joinedParticipantIds, {alice, bob});
    });

    test('an outdated phone is turned away without closing the room', () async {
      start();
      await host();
      await letIn(alice);
      await native.message(ProtocolMessage.hello(protocolVersion: 99, participantId: bob));
      expect((native.ofType('VERSION_REJECTED').single['payload'] as Map)['targetParticipantId'], bob);
      expect(repo.currentState, NetworkConnectionState.ready);
      expect(appState(), SMAppState.ready);
    });

    test('a phone that never finishes joining does not end the room', () async {
      start(handshake: const Duration(milliseconds: 40));
      await host();
      await native.message(hello(alice));
      expect(repo.currentState, NetworkConnectionState.handshaking);
      await Future<void>.delayed(const Duration(milliseconds: 90));
      expect(repo.currentState, NetworkConnectionState.listening);
      expect(appState(), SMAppState.roomReady);
    });

    test('a departed phone leaves the member list', () async {
      start();
      await host();
      await letIn(alice);
      await letIn(bob);
      // Exactly the shape the native side sends.
      await native.message(ProtocolMessage(
        protocolVersion: 1,
        messageId: generateUuidV4(),
        messageType: 'INTERNAL_PARTICIPANT_LEFT',
        senderId: alice,
        generation: 0,
        timestamp: 1,
        payload: {'participantId': alice},
      ));
      final members = container.read(roomLifecycleProvider).members.map((m) => m.participantId);
      expect(members, contains(bob));
      expect(members, isNot(contains(alice)));
    });

    test('can end a room and open another, then join one', () async {
      start();
      for (var round = 0; round < 3; round++) {
        await host();
        expect(appState(), SMAppState.roomReady, reason: 'round $round');
        await container.read(roomLifecycleProvider.notifier).closeRoom();
        expect(appState(), SMAppState.idle, reason: 'after round $round');
      }
      await join();
      await accepted();
      expect(appState(), SMAppState.ready);
      expect(container.read(roomLifecycleProvider).hostEndedRoom, isFalse);
    });

    test('a port failure is reported', () async {
      start();
      container.read(createRoomFlowProvider.notifier).setRoomName('Test');
      await container.read(createRoomFlowProvider.notifier).createRoom();
      await native.error('HOSTING_FAILED');
      await native.state('failed');
      expect(appState(), SMAppState.error);
      expect(container.read(applicationStateProvider).message, contains('Could not open the room'));
    });
  });

  group('participant', () {
    test('introduces itself again after reconnecting', () async {
      start();
      await join();
      await accepted();
      await native.state('reconnecting');
      expect(container.read(applicationStateProvider).isReconnecting, isTrue);
      await native.state('connected');
      expect(native.ofType('HELLO'), hasLength(2));
      await accepted();
      expect(repo.currentState, NetworkConnectionState.ready);
      expect(appState(), SMAppState.ready);
      expect(container.read(applicationStateProvider).isReconnecting, isFalse);
    });

    test('ignores handshakes meant for other phones', () async {
      start();
      await join();
      await native.message(ProtocolMessage.joinAccepted(
        sessionId: session, roomId: 'room', hostParticipantId: alice, participantId: bob,
      ));
      expect(repo.currentState, NetworkConnectionState.handshaking);
      await accepted();
      final requests = native.ofType('JOIN_REQUEST').length;
      await native.message(ProtocolMessage.welcome(
        protocolVersion: currentProtocolVersion, sessionId: session, roomId: 'room', hostParticipantId: alice,
      ));
      expect(native.ofType('JOIN_REQUEST'), hasLength(requests));
    });

    test('is told when the host cannot be reached again', () async {
      start();
      await join();
      await accepted();
      await native.error('RECONNECTION_FAILED');
      await native.state('failed');
      expect(appState(), SMAppState.error);
      expect(container.read(applicationStateProvider).message, 'Lost connection to the host');
    });

    test('leaving is not shown as an error, and joining again works', () async {
      start();
      await join();
      await accepted();
      await container.read(roomLifecycleProvider.notifier).leaveRoom();
      expect(appState(), SMAppState.idle);
      expect(container.read(applicationStateProvider).message, isNull);
      await join();
      await accepted();
      expect(appState(), SMAppState.ready);
    });

    test('the "host ended" notice does not reappear in the next room', () async {
      start();
      await join();
      await accepted();
      await native.message(ProtocolMessage.roomClosed(
        senderId: alice, roomId: 'room', reason: 'Host ended the room',
      ));
      expect(container.read(roomLifecycleProvider).hostEndedRoom, isTrue);
      await container.read(roomLifecycleProvider.notifier).leaveRoom();
      await join();
      await accepted();
      expect(container.read(roomLifecycleProvider).hostEndedRoom, isFalse);
      expect(container.read(roomLifecycleProvider).lifecycleState, RoomLifecycleState.ready);
    });

    test('connection errors use friendly wording', () async {
      start();
      final flow = container.read(joinRoomFlowProvider.notifier)..setHostIpAddress('192.168.1.20');
      await flow.joinRoom();
      await native.error('CONNECTION_REFUSED');
      await native.state('failed');
      final message = container.read(applicationStateProvider).message!;
      expect(message, contains('Could not connect to host'));
      expect(message, isNot(contains('CONNECTION_REFUSED')));
    });
  });
}
