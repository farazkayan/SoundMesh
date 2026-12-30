import 'package:pigeon/pigeon.dart';

@ConfigurePigeon(
  PigeonOptions(
    dartOut: 'lib/src/soundmesh_messages.g.dart',
    dartOptions: DartOptions(),
    kotlinOut:
        'android/app/src/main/kotlin/com/soundmesh/soundmesh/SoundMeshMessages.g.kt',
    kotlinOptions: KotlinOptions(package: 'com.soundmesh.soundmesh'),
    swiftOut: 'ios/Runner/SoundMeshMessages.g.swift',
    swiftOptions: SwiftOptions(),
    copyrightHeader: 'pigeons/copyright.txt',
    dartPackageName: 'soundmesh',
  ),
)

class ConnectionState {
  final String state;
  ConnectionState({required this.state});
}

class DeviceInfo {
  String platformName;
  String osVersion;
  String deviceModel;
  String? brand;
  DeviceInfo({
    required this.platformName,
    required this.osVersion,
    required this.deviceModel,
    this.brand,
  });
}

class CaptureState {
  final String state;
  CaptureState({required this.state});
}

class CaptureMetadata {
  final String sessionId;
  final int generation;
  final int sampleRate;
  final int channelCount;
  final int startedAtNanos;
  CaptureMetadata({
    required this.sessionId,
    required this.generation,
    required this.sampleRate,
    required this.channelCount,
    required this.startedAtNanos,
  });
}

class CaptureError {
  final String code;
  final String message;
  CaptureError({required this.code, required this.message});
}

class CapturePermissionResult {
  final String result;
  final CaptureError? error;
  CapturePermissionResult({required this.result, this.error});
}

class CaptureResult {
  final bool success;
  final CaptureMetadata? metadata;
  final CaptureError? error;
  CaptureResult({required this.success, this.metadata, this.error});
}

class CaptureStateResult {
  final CaptureState state;
  final CaptureMetadata? metadata;
  CaptureStateResult({required this.state, this.metadata});
}

class FrameArrivalStats {
  final int totalFrames;
  final int totalBytes;
  final int silentFrames;
  final int framesPerSecond;
  final int bytesPerSecond;
  final int timestampNanos;
  final bool isReceivingAudio;
  final int peakAmplitude;
  final bool isSilent;
  FrameArrivalStats({
    required this.totalFrames,
    required this.totalBytes,
    required this.silentFrames,
    required this.framesPerSecond,
    required this.bytesPerSecond,
    required this.timestampNanos,
    required this.isReceivingAudio,
    required this.peakAmplitude,
    required this.isSilent,
  });
}

class StreamingMetadata {
  final String sessionId;
  final int generation;
  final int sampleRate;
  final int channelCount;
  final int startedAtNanos;
  StreamingMetadata({
    required this.sessionId,
    required this.generation,
    required this.sampleRate,
    required this.channelCount,
    required this.startedAtNanos,
  });
}

class StreamingState {
  final String state;
  final StreamingMetadata? metadata;
  StreamingState({required this.state, this.metadata});
}

class ReceiveStats {
  final int packetsReceived;
  final int packetsLost;
  final int packetsOutOfOrder;
  final int bufferDepthMs;
  final double lossRate;
  final int timestampNanos;
  final bool isHealthy;
  final int peakAmplitude;
  final bool isSilent;
  ReceiveStats({
    required this.packetsReceived,
    required this.packetsLost,
    required this.packetsOutOfOrder,
    required this.bufferDepthMs,
    required this.lossRate,
    required this.timestampNanos,
    required this.isHealthy,
    this.peakAmplitude = 0,
    this.isSilent = true,
  });
}

class ReceiveState {
  final String state;
  final ReceiveStats? stats;
  ReceiveState({required this.state, this.stats});
}

class OutputState {
  final String state;
  final int bufferedMs;
  OutputState({required this.state, required this.bufferedMs});
}

class OutputError {
  final String code;
  final String message;
  OutputError({required this.code, required this.message});
}

@HostApi()
abstract class AudioOutputPlatform {
  OutputState getOutputState();
}

@FlutterApi()
abstract class AudioOutputFlutterApi {
  void onOutputStateChanged(String state, int bufferedMs);
  void onOutputError(String errorCode, String errorMessage);
}

@HostApi()
abstract class NetworkHostPlatform {
  bool startHosting(int port);
  bool connectToHost(String ipAddress, int port);
  bool sendMessage(String message);
  bool sendChatMessage(String text);
  bool sendProtocolMessage(String message);
  void disconnect();
  String getLocalIpAddress();
  @async
  void setHeartbeatConfig(int intervalMs, int timeoutMs);
  @async
  bool reconnectToHost(String ipAddress, int port);
}

@HostApi()
abstract class DevicePlatform {
  DeviceInfo getDeviceInfo();
}

@HostApi()
abstract class TimingPlatform {
  int getMonotonicTimeNanos();
}

@HostApi()
abstract class AudioCapturePlatform {
  @async
  CapturePermissionResult requestCapturePermission();
  @async
  CaptureResult startCapture();
  @async
  void stopCapture();
  CaptureStateResult getCaptureState();
  bool isIgnoringBatteryOptimizations();
  @async
  void requestIgnoreBatteryOptimizations();
  @async
  void startStreaming();
  @async
  void stopStreaming();
  StreamingState getStreamingState();
}

@HostApi()
abstract class AudioReceivePlatform {
  ReceiveState getReceiveState();
}

@FlutterApi()
abstract class NetworkFlutterApi {
  void onMessageReceived(String message);
  void onConnectionStateChanged(String state);
  void onConnectionError(String errorCode, String errorMessage);
}

@FlutterApi()
abstract class AudioCaptureFlutterApi {
  void onCaptureStateChanged(String state, CaptureMetadata? metadata);
  void onCaptureError(String errorCode, String errorMessage);
  void onCaptureFramesReceived(FrameArrivalStats stats);
  void onStreamStateChanged(String state, StreamingMetadata? metadata);
  void onStreamError(String errorCode, String errorMessage);
}

@FlutterApi()
abstract class AudioReceiveFlutterApi {
  void onStreamStateChanged(String state, ReceiveStats? stats);
}

/// How closely this device follows the room's shared timeline.
class SyncStatusUpdate {
  /// UNSYNCHRONIZED, SYNCHRONIZING, SYNCHRONIZED or DEGRADED.
  final String state;

  /// Host clock minus this device's clock.
  final double? offsetMs;
  final double? rttMs;
  final double? uncertaintyMs;

  /// How far playback is from its target; positive is late. Null while not
  /// playing or not yet aligned.
  final double? playoutErrorMs;
  final int sampleCount;
  final int generation;
  SyncStatusUpdate({
    required this.state,
    this.offsetMs,
    this.rttMs,
    this.uncertaintyMs,
    this.playoutErrorMs,
    required this.sampleCount,
    required this.generation,
  });
}

@FlutterApi()
abstract class SyncFlutterApi {
  void onSyncStatusChanged(SyncStatusUpdate status);
}
