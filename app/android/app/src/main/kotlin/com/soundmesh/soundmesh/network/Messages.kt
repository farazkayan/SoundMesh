package com.soundmesh.soundmesh.network

import org.json.JSONObject
import java.util.UUID

/** Builds the protocol envelope shared with Dart's ProtocolMessage. */
internal fun protocolMessage(
    type: String,
    senderId: String,
    payload: JSONObject? = null,
    sessionId: String? = null,
    generation: Long = 0,
): String = JSONObject().apply {
    put("protocolVersion", 1)
    put("messageId", UUID.randomUUID().toString())
    put("messageType", type)
    if (sessionId != null) put("sessionId", sessionId)
    put("senderId", senderId)
    put("generation", generation)
    put("timestamp", System.currentTimeMillis())
    if (payload != null) put("payload", payload)
}.toString()

internal fun parseMessage(raw: String): JSONObject? = runCatching { JSONObject(raw) }.getOrNull()
