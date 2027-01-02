package com.dukeoftoad.toadpack

import android.Manifest
import android.os.Build
import android.content.Context
import org.json.JSONArray
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy

private const val CHAT_SERVICE_ID = "com.dukeoftoad.toadpack.nearby-chat"
private val CHAT_STRATEGY = Strategy.P2P_CLUSTER

private fun nearbyPermissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 31) {
        add(Manifest.permission.BLUETOOTH_ADVERTISE)
        add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.BLUETOOTH_SCAN)
    } else {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
    if (Build.VERSION.SDK_INT >= 37) add(Manifest.permission.ACCESS_LOCAL_NETWORK)
}.toTypedArray()

@Composable
fun NearbyChatScreen() {
    val context = LocalContext.current
    val client = remember { Nearby.getConnectionsClient(context) }
    val historyPrefs = remember { context.getSharedPreferences("nearby_chat", Context.MODE_PRIVATE) }
    val messages = remember {
        mutableStateListOf<String>().apply {
            val saved = runCatching { JSONArray(historyPrefs.getString("history", "[]")) }.getOrNull()
            if (saved != null) for (i in 0 until saved.length()) add(saved.optString(i))
        }
    }
    fun appendMessage(message: String) {
        if (messages.size >= 500) messages.removeAt(0)
        messages += message.take(4_000)
        val saved = JSONArray()
        messages.forEach { saved.put(it) }
        historyPrefs.edit().putString("history", saved.toString()).apply()
    }
    var connectedEndpoint by remember { mutableStateOf<String?>(null) }
    var pendingEndpoint by remember { mutableStateOf<String?>(null) }
    var verificationDigits by remember { mutableStateOf("") }
    var requestingEndpoint by remember { mutableStateOf<String?>(null) }
    var status by rememberSaveable { mutableStateOf("Start discovery to find a nearby toadPACK device.") }
    var outgoing by rememberSaveable { mutableStateOf("") }
    var discovering by remember { mutableStateOf(false) }

    val payloadCallback = remember {
        object : PayloadCallback() {
            override fun onPayloadReceived(endpointId: String, payload: Payload) {
                val text = payload.asBytes()?.toString(Charsets.UTF_8) ?: return
                appendMessage("Peer: $text")
            }

            override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
        }
    }
    val lifecycleCallback = remember(client, payloadCallback) {
        object : ConnectionLifecycleCallback() {
            override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
                pendingEndpoint = endpointId
                requestingEndpoint = null
                verificationDigits = info.authenticationDigits
                status = "Verify the same code on both devices before accepting."
            }

            override fun onConnectionResult(endpointId: String, resolution: ConnectionResolution) {
                if (resolution.status.isSuccess) {
                    connectedEndpoint = endpointId
                    pendingEndpoint = null
                    verificationDigits = ""
                    status = "Connected. Messages are sent directly between devices."
                } else {
                    status = "Connection failed: ${resolution.status.statusCode}"
                    pendingEndpoint = null
                    requestingEndpoint = null
                }
            }

            override fun onDisconnected(endpointId: String) {
                if (connectedEndpoint == endpointId) connectedEndpoint = null
                if (pendingEndpoint == endpointId) pendingEndpoint = null
                status = "Peer disconnected."
            }
        }
    }
    val discoveryCallback = remember(client, lifecycleCallback) {
        object : EndpointDiscoveryCallback() {
            override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
                if (connectedEndpoint == null && pendingEndpoint == null && requestingEndpoint == null) {
                    requestingEndpoint = endpointId
                    status = "Found ${info.endpointName}; check the verification code before accepting."
                    client.requestConnection("toadPACK", endpointId, lifecycleCallback)
                        .addOnFailureListener { requestingEndpoint = null; status = "Could not request connection: ${it.message}" }
                }
            }

            override fun onEndpointLost(endpointId: String) { if (requestingEndpoint == endpointId) requestingEndpoint = null }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.isNotEmpty() && grants.values.all { it }) {
            discovering = true
            startNearby(client, lifecycleCallback, discoveryCallback) { status = it }
        } else {
            discovering = false
            status = "Nearby permissions were denied. Discovery is stopped."
        }
    }

    DisposableEffect(client) {
        onDispose {
            client.stopAdvertising()
            client.stopDiscovery()
            client.stopAllEndpoints()
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScreenHeader("Nearby chat", "Confirm the same code on both devices before accepting.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = {
                if (discovering) {
                    client.stopAdvertising()
                    client.stopDiscovery()
                    client.stopAllEndpoints()
                    discovering = false
                    connectedEndpoint = null
                    pendingEndpoint = null
                    verificationDigits = ""
                    status = "Discovery stopped."
                } else {
                    permissionLauncher.launch(nearbyPermissions())
                }
            }, modifier = Modifier.weight(1f)) { Text(if (discovering) "Stop discovery" else "Start discovery") }
            TextButton(onClick = {
                messages.clear()
                historyPrefs.edit().remove("history").apply()
            }, enabled = messages.isNotEmpty()) { Text("Clear (${messages.size})") }
        }
        pendingEndpoint?.let { endpoint ->
            Text("Verification code: $verificationDigits")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    client.acceptConnection(endpoint, payloadCallback)
                        .addOnFailureListener { status = "Could not accept: ${it.message}" }
                }) { Text("Accept verified peer") }
                Button(onClick = {
                    client.rejectConnection(endpoint)
                    pendingEndpoint = null
                    status = "Connection rejected."
                }) { Text("Reject") }
            }
        }
        StatusBanner(status, isError = status.contains("failed", true) || status.contains("denied", true) || status.contains("could not", true) || status.contains("disconnected", true))
        if (messages.isEmpty()) {
            EmptyStateCard("No messages yet", "Connect to a nearby device and send a message. Your conversation history stays on this phone.")
        }
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(messages) { message ->
                val isSelf = message.startsWith("You: ")
                val isPeer = message.startsWith("Peer: ")
                val displayText = when {
                    isSelf -> message.removePrefix("You: ")
                    isPeer -> message.removePrefix("Peer: ")
                    else -> message
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (isSelf) Arrangement.End else Arrangement.Start
                ) {
                    Card(
                        modifier = Modifier.widthIn(max = 290.dp),
                        shape = RoundedCornerShape(
                            topStart = 14.dp,
                            topEnd = 14.dp,
                            bottomStart = if (isSelf) 14.dp else 4.dp,
                            bottomEnd = if (isSelf) 4.dp else 14.dp
                        ),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelf) ToadPalette.Accent.copy(alpha = 0.22f) else ToadPalette.SurfaceElevated
                        )
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (isSelf || isPeer) {
                                Text(
                                    if (isSelf) "You" else "Peer",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelf) ToadPalette.Accent else ToadPalette.TextMuted
                                )
                            }
                            Text(displayText, style = MaterialTheme.typography.bodyMedium, color = ToadPalette.TextPrimary)
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = outgoing,
                onValueChange = { outgoing = it.take(4_000) },
                modifier = Modifier.weight(1f),
                label = { Text("Message") }
            )
            Button(enabled = connectedEndpoint != null && outgoing.isNotBlank(), onClick = {
                val text = outgoing.trim()
                val endpoint = connectedEndpoint ?: return@Button
                client.sendPayload(endpoint, Payload.fromBytes(text.toByteArray(Charsets.UTF_8)))
                    .addOnSuccessListener {
                        appendMessage("You: $text")
                        outgoing = ""
                    }
                    .addOnFailureListener { status = "Message failed: ${it.message}" }
            }) { Text("Send") }
        }
    }
}

private fun startNearby(
    client: ConnectionsClient,
    lifecycleCallback: ConnectionLifecycleCallback,
    discoveryCallback: EndpointDiscoveryCallback,
    onStatus: (String) -> Unit
) {
    val options = com.google.android.gms.nearby.connection.AdvertisingOptions.Builder()
        .setStrategy(CHAT_STRATEGY)
        .build()
    val discoveryOptions = com.google.android.gms.nearby.connection.DiscoveryOptions.Builder()
        .setStrategy(CHAT_STRATEGY)
        .build()
    client.startAdvertising("toadPACK", CHAT_SERVICE_ID, lifecycleCallback, options)
        .addOnSuccessListener { onStatus("Advertising for peers.") }
        .addOnFailureListener { onStatus("Advertising failed: ${it.message}") }
    client.startDiscovery(CHAT_SERVICE_ID, discoveryCallback, discoveryOptions)
        .addOnSuccessListener { onStatus("Advertising and discovering nearby peers.") }
        .addOnFailureListener { onStatus("Discovery failed: ${it.message}") }
}
