package com.soundmesh.soundmesh

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import android.util.Log
import com.soundmesh.soundmesh.capture.AudioCaptureEngine
import com.soundmesh.soundmesh.capture.AudioCaptureService
import com.soundmesh.soundmesh.capture.CaptureErrorClassifier
import com.soundmesh.soundmesh.capture.CaptureSessionState
import com.soundmesh.soundmesh.capture.CaptureStateMachine
import com.soundmesh.soundmesh.capture.MediaProjectionHelper
import com.soundmesh.soundmesh.discovery.DiscoveryService
import com.soundmesh.soundmesh.network.KeepAlive
import com.soundmesh.soundmesh.network.LocalNetwork
import com.soundmesh.soundmesh.network.RoomClient
import com.soundmesh.soundmesh.network.RoomHost
import com.soundmesh.soundmesh.network.protocolMessage
import com.soundmesh.soundmesh.output.AudioOutputEngine
import com.soundmesh.soundmesh.output.HostSpeaker
import com.soundmesh.soundmesh.output.PlaybackService
import com.soundmesh.soundmesh.sync.ClockSync
import com.soundmesh.soundmesh.sync.ClockSyncClient
import com.soundmesh.soundmesh.sync.ClockSyncServer
import com.soundmesh.soundmesh.transport.AudioPacket
import com.soundmesh.soundmesh.transport.AudioReceiveEngine
import com.soundmesh.soundmesh.transport.AudioTransportEngine
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.InetAddress

/**
 * Connects Flutter to the native engines. Timing-critical work never passes
 * through Flutter; it only receives state.
 */
class MainActivity : FlutterActivity(), DevicePlatform, TimingPlatform, NetworkHostPlatform,
    AudioCapturePlatform, AudioReceivePlatform, AudioOutputPlatform {

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // All devices compare this clock; it keeps counting while the CPU sleeps.
    private val clock: () -> Long = { SystemClock.elapsedRealtimeNanos() }

    private var networkApi: NetworkFlutterApi? = null
    private var captureApi: AudioCaptureFlutterApi? = null
    private var receiveApi: AudioReceiveFlutterApi? = null
    private var outputApi: AudioOutputFlutterApi? = null
    private var syncApi: SyncFlutterApi? = null

    @Volatile private var heartbeatIntervalMs = 5_000L
    @Volatile private var heartbeatTimeoutMs = 15_000L

    private lateinit var keepAlive: KeepAlive
    private lateinit var discovery: DiscoveryService
    private lateinit var hostSpeaker: HostSpeaker

    private val clockSync = ClockSync()
    private val clockServer = ClockSyncServer(clock)
    private val clockClient = ClockSyncClient(clockSync, clock) { t1 ->
        client.send(protocolMessage("TIME_SYNC_REQUEST", "participant", JSONObject().put("t1", t1)))
    }

    private val output = AudioOutputEngine { message ->
        Log.e(TAG, message)
        toFlutter {
            outputApi?.onOutputStateChanged("ERROR", 0)
            outputApi?.onOutputError("OUTPUT_FAILURE", message)
        }
    }

    // ---- Host ----

    private val host = RoomHost(
        object : RoomHost.Listener {
            override fun onHosting() = notifyConnection("connected")

            override fun onHostingFailed(message: String) {
                Log.e(TAG, "Hosting failed: $message")
                notifyConnectionError("HOSTING_FAILED", message)
                notifyConnection("failed")
            }

            override fun onParticipantConnected(participantId: String) =
                transport.onParticipantConnected(participantId)

            override fun onParticipantLeft(participantId: String) = notifyMessage(
                // Dart only accepts UUIDs as sender ids.
                protocolMessage(
                    "INTERNAL_PARTICIPANT_LEFT", participantId,
                    JSONObject().put("participantId", participantId),
                ),
            )

            override fun onMessage(raw: String) = notifyMessage(raw)
        },
        clock,
        heartbeatIntervalMs = { heartbeatIntervalMs },
        heartbeatTimeoutMs = { heartbeatTimeoutMs },
    )

    private val transport: AudioTransportEngine = AudioTransportEngine(
        broadcastControl = { host.send(it) },
        broadcastAudio = { host.broadcastAudio(it) },
        sendTo = { id, raw -> host.sendTo(id, raw) },
        onPacket = { hostSpeaker.onPacket(it) },
        notifyState = { state, metadata ->
            if (metadata != null) {
                hostSpeaker.start(
                    metadata.sampleRate.toInt(), metadata.channelCount.toInt(),
                    AudioTransportEngine.PLAYOUT_DELAY_MS,
                )
            } else {
                hostSpeaker.stop()
            }
            toFlutter { captureApi?.onStreamStateChanged(state, metadata) }
        },
        clock = clock,
    )

    // ---- Participant ----

    private val receiver: AudioReceiveEngine = AudioReceiveEngine(
        startOutput = { format, buffer ->
            output.start(
                AudioOutputEngine.Config(
                    format.sampleRate, format.channelCount, format.playoutDelayMs,
                    AudioAttributes.USAGE_MEDIA,
                ) {
                    clockSync.estimate(clock())?.takeIf { it.sampleCount >= ClockSync.MIN_SAMPLES }?.offsetNs
                },
                buffer,
            )
            toFlutter { outputApi?.onOutputStateChanged("PLAYING", 0) }
        },
        stopOutput = {
            output.stop()
            toFlutter { outputApi?.onOutputStateChanged("STOPPED", 0) }
        },
        notifyState = { state, stats -> toFlutter { receiveApi?.onStreamStateChanged(state, stats) } },
        clock = clock,
    )

    @Volatile private var hostAddress = ""
    @Volatile private var hostPort = 0
    @Volatile private var streamGeneration = 0L

    private val client: RoomClient = RoomClient(
        object : RoomClient.Listener {
            override fun onConnecting() = notifyConnection("connecting")

            override fun onConnected() {
                runCatching { clockClient.start(InetAddress.getByName(hostAddress), hostPort) }
                    .onFailure { Log.e(TAG, "Clock measurement could not start", it) }
                notifyConnection("connected")
            }

            override fun onReconnecting() = notifyConnection("reconnecting")

            override fun onConnectionLost() {
                clockClient.stop()
                receiver.stop()
            }

            override fun onFailed(code: String, message: String) {
                endParticipantSession()
                notifyConnectionError(code, message)
                notifyConnection("failed")
            }

            override fun onRoomClosed() {
                endParticipantSession()
                notifyConnection("disconnected")
            }

            override fun onMessage(raw: String, type: String, json: JSONObject) =
                receiveFromHost(raw, type, json)
        },
        heartbeatIntervalMs = { heartbeatIntervalMs },
        heartbeatTimeoutMs = { heartbeatTimeoutMs },
    )

    private fun receiveFromHost(raw: String, type: String, json: JSONObject) {
        val generation = json.optLong("generation", 0L)
        val payload = json.optJSONObject("payload")
        when (type) {
            "AUDIO_PACKET" -> {
                val data = payload?.optString("data", "") ?: return
                val packet = runCatching {
                    AudioPacket.fromByteArray(Base64.decode(data, Base64.NO_WRAP))
                }.getOrNull() ?: return
                receiver.onAudioPacket(packet)
            }
            "AUDIO_STREAM_INFO" -> {
                streamGeneration = generation
                receiver.onStreamInfo(
                    AudioReceiveEngine.Format(
                        sessionId = json.optString("sessionId", ""),
                        generation = generation,
                        sampleRate = payload?.optInt("sampleRate", 0) ?: 0,
                        channelCount = payload?.optInt("channelCount", 0) ?: 0,
                        playoutDelayMs = payload?.optLong("playoutDelayMs", AudioTransportEngine.PLAYOUT_DELAY_MS)
                            ?: AudioTransportEngine.PLAYOUT_DELAY_MS,
                    ),
                )
            }
            "AUDIO_STREAM_START" -> receiver.onStreamStart(generation)
            "AUDIO_STREAM_STOP" -> receiver.onStreamStop(generation)
            "TIME_SYNC_RESPONSE" -> {
                val t4 = clock()
                val t1 = payload?.optLong("t1", 0L) ?: return
                clockSync.addSample(t1, payload.optLong("t2", 0L), payload.optLong("t3", 0L), t4)
            }
            else -> notifyMessage(raw)
        }
    }

    private fun endParticipantSession() {
        clockClient.stop()
        receiver.stop()
        main.post {
            if (host.isHosting || client.isActive) return@post
            keepAlive.release()
            PlaybackService.stop()
        }
    }

    // ---- Progress reports ----

    private val reporter = object : Runnable {
        override fun run() {
            receiver.report()
            reportSync()
            main.postDelayed(this, REPORT_INTERVAL_MS)
        }
    }

    private fun reportSync() {
        val streaming = transport.getState().metadata
        val update = when {
            client.isActive -> {
                val estimate = clockSync.estimate(clock())
                SyncStatusUpdate(
                    state = (estimate?.state ?: ClockSync.State.UNSYNCHRONIZED).name,
                    offsetMs = estimate?.let { it.offsetNs / 1e6 },
                    rttMs = estimate?.let { it.rttNs / 1e6 },
                    uncertaintyMs = estimate?.let { it.uncertaintyNs / 1e6 },
                    playoutErrorMs = output.alignmentErrorMs(),
                    sampleCount = (estimate?.sampleCount ?: 0).toLong(),
                    generation = streamGeneration,
                )
            }
            streaming != null -> {
                val error = output.alignmentErrorMs()
                SyncStatusUpdate(
                    state = when {
                        error != null -> "SYNCHRONIZED"
                        output.isRunning -> "SYNCHRONIZING"
                        // Direct playback: heard ahead of the participants.
                        else -> "DEGRADED"
                    },
                    offsetMs = 0.0,
                    playoutErrorMs = error,
                    sampleCount = 0,
                    generation = streaming.generation,
                )
            }
            else -> return
        }
        toFlutter { syncApi?.onSyncStatusChanged(update) }
    }

    // ---- Lifecycle ----

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            // Clean up after a previous process that was killed mid-session.
            AudioCaptureService.stop(this)
            HostSpeaker.restoreVolumes(this)
        }
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        keepAlive = KeepAlive(this)
        discovery = DiscoveryService(applicationContext)
        hostSpeaker = HostSpeaker(this, output)

        val messenger = flutterEngine.dartExecutor.binaryMessenger
        DevicePlatform.setUp(messenger, this)
        TimingPlatform.setUp(messenger, this)
        NetworkHostPlatform.setUp(messenger, this)
        AudioCapturePlatform.setUp(messenger, this)
        AudioReceivePlatform.setUp(messenger, this)
        AudioOutputPlatform.setUp(messenger, this)
        networkApi = NetworkFlutterApi(messenger)
        captureApi = AudioCaptureFlutterApi(messenger)
        receiveApi = AudioReceiveFlutterApi(messenger)
        outputApi = AudioOutputFlutterApi(messenger)
        syncApi = SyncFlutterApi(messenger)
        setUpDiscovery(MethodChannel(messenger, "soundmesh/discovery"))
        main.post(reporter)
    }

    override fun onDestroy() {
        main.removeCallbacks(reporter)
        leaveEverything()
        captureEngine?.shutdownNow()
        discovery.dispose()
        scope.cancel()
        networkApi = null
        captureApi = null
        receiveApi = null
        outputApi = null
        syncApi = null
        super.onDestroy()
    }

    /** Flutter must be called on the main thread, where launches also run in order. */
    private fun toFlutter(call: suspend () -> Unit) {
        scope.launch(Dispatchers.Main) {
            try {
                call()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "Flutter did not take an event: ${e.message}")
            }
        }
    }

    private fun notifyConnection(state: String) = toFlutter { networkApi?.onConnectionStateChanged(state) }
    private fun notifyMessage(raw: String) = toFlutter { networkApi?.onMessageReceived(raw) }
    private fun notifyConnectionError(code: String, message: String) =
        toFlutter { networkApi?.onConnectionError(code, message) }

    // ---- NetworkHostPlatform ----

    override fun startHosting(port: Long): Boolean {
        if (port !in 1..65535) return false
        if (host.isHosting) return true
        client.disconnect()
        clockClient.stop()
        receiver.stop()
        PlaybackService.stop()
        keepAlive.acquire()
        runCatching { clockServer.start(port.toInt()) }
            .onFailure { Log.w(TAG, "Clock port unavailable; phones will measure over the room connection", it) }
        host.start(port.toInt())
        return true
    }

    override fun connectToHost(ipAddress: String, port: Long): Boolean {
        if (port !in 1..65535) return false
        leaveEverything()
        hostAddress = ipAddress
        hostPort = port.toInt()
        keepAlive.acquire()
        PlaybackService.start(this)
        client.connect(ipAddress, port.toInt())
        return true
    }

    override suspend fun reconnectToHost(ipAddress: String, port: Long): Boolean =
        withContext(Dispatchers.Main) { !host.isHosting && connectToHost(ipAddress, port) }

    override fun disconnect() = leaveEverything()

    private fun leaveEverything() {
        discovery.stopBroadcast()
        // Queue the stream's end before the connections close.
        transport.stop()
        host.stop()
        clockServer.stop()
        client.disconnect()
        clockClient.stop()
        receiver.stop()
        keepAlive.release()
        PlaybackService.stop()
        scope.launch { captureEngine?.stop() }
    }

    override fun sendMessage(message: String) = sendProtocolMessage(message)
    override fun sendChatMessage(text: String) = sendProtocolMessage(text)
    override fun sendProtocolMessage(message: String): Boolean =
        if (host.isHosting) host.send(message) else client.send(message)

    override fun getLocalIpAddress(): String = LocalNetwork.bestIp() ?: "127.0.0.1"

    override suspend fun setHeartbeatConfig(intervalMs: Long, timeoutMs: Long) {
        heartbeatIntervalMs = intervalMs.coerceAtLeast(500)
        heartbeatTimeoutMs = timeoutMs.coerceAtLeast(heartbeatIntervalMs * 2)
    }

    // ---- DevicePlatform, TimingPlatform ----

    override fun getDeviceInfo() = DeviceInfo(
        platformName = "Android",
        osVersion = Build.VERSION.RELEASE,
        deviceModel = Build.MODEL,
        brand = Build.BRAND,
    )

    override fun getMonotonicTimeNanos(): Long = clock()

    // ---- AudioReceivePlatform, AudioOutputPlatform ----

    override fun getReceiveState(): ReceiveState = receiver.getState()

    override fun getOutputState(): OutputState =
        OutputState(state = if (output.isRunning) "PLAYING" else "IDLE", bufferedMs = 0)

    // ---- AudioCapturePlatform ----

    private val captureStateMachine = CaptureStateMachine()
    private var projectionHelper: MediaProjectionHelper? = null
    private var captureEngine: AudioCaptureEngine? = null
    @Volatile private var captureReceiving = false
    @Volatile private var captureSilent = false

    private fun ensureCapture(): Pair<MediaProjectionHelper, AudioCaptureEngine> {
        val helper = projectionHelper ?: MediaProjectionHelper(this).also { projectionHelper = it }
        val engine = captureEngine ?: AudioCaptureEngine(
            context = this,
            scope = scope,
            helper = helper,
            stateMachine = captureStateMachine,
            notifyState = { state, metadata ->
                // However capture ends (button, notification, revoked), the
                // stream ends with it.
                if (state != CaptureSessionState.CAPTURING.name) endStream()
                toFlutter { captureApi?.onCaptureStateChanged(state, metadata) }
            },
            notifyError = { code, message -> toFlutter { captureApi?.onCaptureError(code, message) } },
            notifyFrameStats = { stats ->
                captureReceiving = stats.isReceivingAudio
                captureSilent = stats.isSilent
                toFlutter { captureApi?.onCaptureFramesReceived(stats) }
            },
            notifyNotificationUpdate = { receiving, silent ->
                AudioCaptureService.updateNotification(receiving, silent)
            },
            onFrameCaptured = transport::onPcmFrame,
        ).also { captureEngine = it }
        return helper to engine
    }

    private fun captureFailure(code: String, message: String) =
        CapturePermissionResult(result = "DENIED", error = CaptureError(code, message))

    override suspend fun requestCapturePermission(): CapturePermissionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return captureFailure(CaptureErrorClassifier.CAPTURE_UNSUPPORTED, "Sharing audio needs Android 10 or newer")
        }
        val (helper, _) = ensureCapture()
        if (!captureStateMachine.beginPermissionRequest()) {
            return captureFailure(
                CaptureErrorClassifier.CAPTURE_START_FAILED,
                "Cannot request capture permission from state ${captureStateMachine.state()}",
            )
        }
        notifyCaptureState(CaptureSessionState.REQUESTING_PERMISSION)
        return try {
            val granted = helper.requestPermission() != null
            notifyCaptureState(captureStateMachine.onPermissionResult(granted))
            if (granted) CapturePermissionResult(result = "GRANTED", error = null)
            else captureFailure(CaptureErrorClassifier.PERMISSION_DENIED, "Permission to share audio was declined")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val classified = CaptureErrorClassifier.classify(e)
            captureStateMachine.onPermissionFailed(classified.code, classified.message)
            toFlutter { captureApi?.onCaptureError(classified.code, classified.message) }
            notifyCaptureState(CaptureSessionState.FAILED)
            captureFailure(classified.code, classified.message)
        }
    }

    private fun notifyCaptureState(state: CaptureSessionState) =
        toFlutter { captureApi?.onCaptureStateChanged(state.name, null) }

    override suspend fun startCapture(): CaptureResult = ensureCapture().second.start()

    override suspend fun stopCapture() {
        captureEngine?.stop()
    }

    override fun getCaptureState() = CaptureStateResult(
        state = CaptureState(captureStateMachine.state().name),
        metadata = captureEngine?.currentMetadata(),
    )

    override suspend fun startStreaming() {
        val metadata = captureEngine?.currentMetadata() ?: return
        transport.start(metadata)
        AudioCaptureService.updateNotificationWithStreaming(captureReceiving, captureSilent, "STREAMING")
    }

    override suspend fun stopStreaming() = endStream()

    private fun endStream() {
        transport.stop()
        AudioCaptureService.updateNotificationWithStreaming(captureReceiving, captureSilent, "STOPPED")
    }

    override fun getStreamingState(): StreamingState = transport.getState()

    override fun isIgnoringBatteryOptimizations(): Boolean =
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    override suspend fun requestIgnoreBatteryOptimizations() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:$packageName"))
        withContext(Dispatchers.Main) {
            runCatching { startActivity(intent) }
                .onFailure { Log.e(TAG, "Battery optimisation screen unavailable", it) }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        projectionHelper?.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        projectionHelper?.onRuntimePermissionResult(requestCode, permissions, grantResults)
    }

    // ---- Discovery channel ----

    private fun setUpDiscovery(channel: MethodChannel) {
        fun announce(event: Map<String, Any?>) = toFlutter { channel.invokeMethod("onDiscoveryEvent", event) }

        channel.setMethodCallHandler { call, result ->
            when (call.method) {
                "startBroadcast" -> result.success(
                    discovery.startBroadcast(
                        code = call.argument<String>("code") ?: "",
                        hostIp = call.argument<String>("hostIp") ?: "",
                        hostPort = call.argument<Int>("hostPort") ?: 0,
                        roomId = call.argument<String>("roomId") ?: "",
                        hostName = call.argument<String>("hostName"),
                        expiresAt = call.argument<Number>("expiresAt")?.toLong(),
                        intervalSeconds = call.argument<Int>("intervalSeconds") ?: 2,
                    ),
                )
                "stopBroadcast" -> {
                    discovery.stopBroadcast()
                    result.success(true)
                }
                "startScan" -> {
                    val started = discovery.startScan(
                        targetCode = call.argument<String>("code") ?: "",
                        timeoutSeconds = call.argument<Int>("timeoutSeconds") ?: 15,
                        onAnnouncement = { found ->
                            announce(
                                mapOf(
                                    "code" to found.code,
                                    "hostIp" to found.hostIp,
                                    "hostPort" to found.hostPort,
                                    "protocolVersion" to found.protocolVersion,
                                    "roomId" to found.roomId,
                                    "hostName" to found.hostName,
                                    "expiresAt" to found.expiresAt,
                                    "isTimeout" to false,
                                ),
                            )
                        },
                        onTimeout = {
                            announce(
                                mapOf(
                                    "code" to "", "hostIp" to "", "hostPort" to 0,
                                    "protocolVersion" to 0, "roomId" to "", "hostName" to "",
                                    "isTimeout" to true,
                                ),
                            )
                        },
                    )
                    if (started) result.success(true)
                    else result.error("SCAN_FAILED", "Could not listen for rooms on this network", null)
                }
                "stopScan" -> {
                    discovery.stopScan()
                    result.success(true)
                }
                "getLocalIpAddress" -> result.success(LocalNetwork.bestIp())
                "hasLocalNetworkPermission", "requestLocalNetworkPermission" ->
                    result.success(discovery.hasLocalNetworkPermission())
                else -> result.notImplemented()
            }
        }
    }

    private companion object {
        const val TAG = "SoundMesh"
        const val REPORT_INTERVAL_MS = 500L
    }
}
