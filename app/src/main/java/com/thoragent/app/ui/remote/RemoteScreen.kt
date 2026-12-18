package com.thoragent.app.ui.remote

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import com.thoragent.app.core.remote.Pairing
import com.thoragent.app.core.remote.RemoteGateway
import com.thoragent.app.core.remote.RemoteMessage
import com.thoragent.app.core.remote.RemoteSession
import com.thoragent.app.data.keystore.KeystoreCrypto
import com.thoragent.app.ui.icons.ThorIcons
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * RemoteScreen — "Komputer": pairing Thor di komputer (alamat gateway +
 * token sesi, atau tempel kode thor://pair), lalu sesi/chat/model remote.
 * Provider bebas diatur di komputer; HP hanya memilih. Tanpa relay —
 * notifikasi push menyusul tahap 2.
 */
class RemoteViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("thor_remote", 0)
    private var gateway: RemoteGateway? = null

    val address = MutableStateFlow(prefs.getString("address", "") ?: "")
    val connected = MutableStateFlow(false)
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val statusLine = MutableStateFlow("")
    val modelLine = MutableStateFlow("")
    val sessions = MutableStateFlow<List<RemoteSession>>(emptyList())
    val activeSession = MutableStateFlow<RemoteSession?>(null)
    val messages = MutableStateFlow<List<RemoteMessage>>(emptyList())
    val streaming = MutableStateFlow("")
    val modelChoices = MutableStateFlow<List<Pair<String, String>>>(emptyList())

    fun savedToken(): String = KeystoreCrypto.decrypt(prefs.getString("token", "") ?: "")

    fun connect(rawAddress: String, rawToken: String) {
        val pairing = Pairing.parse(rawAddress, rawToken)
        if (pairing == null) {
            error.value = "Alamat gateway tidak terbaca"
            return
        }
        viewModelScope.launch {
            busy.value = true
            error.value = null
            try {
                val gw = RemoteGateway(pairing)
                val status = gw.status()
                gateway = gw
                address.value = pairing.baseUrl
                prefs.edit()
                    .putString("address", pairing.baseUrl)
                    .putString("token", KeystoreCrypto.encrypt(pairing.token))
                    .apply()
                connected.value = true
                statusLine.value = "Terhubung ke ${pairing.baseUrl}" +
                    (status["version"]?.jsonPrimitive?.contentOrNull?.let { " · Thor $it" } ?: "")
                refreshModel()
                refreshSessions()
                listenEvents(gw)
            } catch (e: Exception) {
                error.value = "Gagal terhubung: ${e.message}"
                connected.value = false
            } finally {
                busy.value = false
            }
        }
    }

    fun disconnect() {
        gateway?.disconnect()
        gateway = null
        connected.value = false
        activeSession.value = null
        messages.value = emptyList()
        prefs.edit().remove("token").apply()
    }

    private fun listenEvents(gw: RemoteGateway) {
        viewModelScope.launch {
            gw.events.collect { event ->
                val active = activeSession.value ?: return@collect
                if (event.sessionId.isNotEmpty() && event.sessionId != active.id) return@collect
                when {
                    event.type.contains("delta") || event.type.contains("chunk") ->
                        streaming.value += event.text
                    event.type.contains("complete") || event.type.contains("done") -> {
                        val done = streaming.value.ifBlank { event.text }
                        if (done.isNotBlank()) {
                            messages.value = messages.value + RemoteMessage("assistant", done)
                        }
                        streaming.value = ""
                    }
                }
            }
        }
    }

    fun refreshSessions() {
        val gw = gateway ?: return
        viewModelScope.launch {
            try { sessions.value = gw.sessions() }
            catch (e: Exception) { error.value = e.message }
        }
    }

    fun refreshModel() {
        val gw = gateway ?: return
        viewModelScope.launch {
            try {
                val info = gw.modelInfo()
                val model = info["model"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val provider = info["provider"]?.jsonPrimitive?.contentOrNull.orEmpty()
                modelLine.value = listOf(provider, model).filter { it.isNotBlank() }
                    .joinToString(" · ").ifBlank { "Model belum terbaca" }
                val options = gw.modelOptions()
                modelChoices.value = parseModelChoices(options)
            } catch (e: Exception) {
                modelLine.value = "Model belum terbaca: ${e.message}"
            }
        }
    }

    fun chooseModel(provider: String, model: String) {
        val gw = gateway ?: return
        viewModelScope.launch {
            try {
                gw.setModel(model, provider.ifBlank { null })
                refreshModel()
            } catch (e: Exception) { error.value = e.message }
        }
    }

    fun openSession(session: RemoteSession) {
        val gw = gateway ?: return
        activeSession.value = session
        messages.value = emptyList()
        streaming.value = ""
        viewModelScope.launch {
            try {
                messages.value = gw.messages(session.id)
                gw.resumeSession(session.id)
            } catch (e: Exception) { error.value = e.message }
        }
    }

    fun newSession() {
        val gw = gateway ?: return
        viewModelScope.launch {
            busy.value = true
            try {
                val id = gw.createSession()
                val session = RemoteSession(id, "Sesi baru", "")
                sessions.value = listOf(session) + sessions.value
                activeSession.value = session
                messages.value = emptyList()
            } catch (e: Exception) { error.value = e.message }
            finally { busy.value = false }
        }
    }

    fun send(text: String) {
        val gw = gateway ?: return
        val session = activeSession.value ?: return
        if (text.isBlank()) return
        messages.value = messages.value + RemoteMessage("user", text)
        streaming.value = ""
        viewModelScope.launch {
            try { gw.submitPrompt(session.id, text) }
            catch (e: Exception) { error.value = e.message }
        }
    }

    companion object {
        fun parseModelChoices(root: JsonObject): List<Pair<String, String>> {
            val out = mutableListOf<Pair<String, String>>()
            fun walk(element: Any?, provider: String) {
                when (element) {
                    is JsonArray -> element.forEach { walk(it, provider) }
                    is JsonObject -> {
                        val model = element["model"]?.jsonPrimitive?.contentOrNull
                            ?: element["id"]?.jsonPrimitive?.contentOrNull
                        val prov = element["provider"]?.jsonPrimitive?.contentOrNull ?: provider
                        if (!model.isNullOrBlank() && element.size <= 6) out += prov to model
                        element.values.forEach { walk(it, prov) }
                    }
                }
            }
            walk(root, "")
            return out.distinct().take(60)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(nav: NavHostController, vm: RemoteViewModel = viewModel()) {
    val context = LocalContext.current
    val connected by vm.connected.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    val statusLine by vm.statusLine.collectAsState()
    val modelLine by vm.modelLine.collectAsState()
    val sessions by vm.sessions.collectAsState()
    val active by vm.activeSession.collectAsState()
    val messages by vm.messages.collectAsState()
    val streaming by vm.streaming.collectAsState()
    val choices by vm.modelChoices.collectAsState()

    var address by remember { mutableStateOf(vm.address.value) }
    var token by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var showModels by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (address.isNotBlank() && !connected) vm.connect(address, vm.savedToken())
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Komputer") },
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(ThorIcons.ArrowBack, "Kembali")
                    }
                }
            )
        }
    ) { pad ->
        Column(
            modifier = Modifier.padding(pad).fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "Kendalikan Thor di komputermu dari HP. Masukkan alamat gateway " +
                    "(LAN/Tailscale) dan token sesi, atau tempel kode pairing thor://pair.",
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                label = { Text("Alamat gateway / kode pairing") },
                placeholder = { Text("192.168.1.10:9120") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("Token sesi (kosongkan bila tanpa sign-in)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { vm.connect(address, token) },
                    enabled = !busy
                ) { Text(if (busy) "Menyambung…" else "Sambungkan") }
                if (connected) {
                    OutlinedButton(onClick = { vm.disconnect() }) { Text("Putuskan") }
                }
            }
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
            }
            if (connected) {
                Text(statusLine, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Model: $modelLine", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { showModels = !showModels }) {
                        Text(if (showModels) "Tutup" else "Ganti")
                    }
                }
                if (showModels) {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(choices) { (provider, model) ->
                            TextButton(onClick = {
                                vm.chooseModel(provider, model)
                                showModels = false
                            }) {
                                Text(listOf(provider, model).filter { it.isNotBlank() }
                                    .joinToString(" · "))
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.newSession() }, enabled = !busy) {
                        Text("Sesi baru")
                    }
                    OutlinedButton(onClick = { vm.refreshSessions() }) { Text("Muat sesi") }
                }
                if (active == null) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(sessions) { session ->
                            Card(onClick = { vm.openSession(session) }) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(session.title, style = MaterialTheme.typography.titleSmall)
                                    if (session.model.isNotBlank()) {
                                        Text(session.model, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Text(active!!.title, style = MaterialTheme.typography.titleMedium)
                    val listState = rememberLazyListState()
                    LaunchedEffect(messages.size, streaming) {
                        val count = messages.size + if (streaming.isNotBlank()) 1 else 0
                        if (count > 0) listState.animateScrollToItem(count - 1)
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(messages) { message ->
                            Card {
                                Column(Modifier.padding(12.dp)) {
                                    Text(
                                        if (message.role == "user") "Kamu" else "Thor",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(message.text)
                                }
                            }
                        }
                        if (streaming.isNotBlank()) {
                            item {
                                Card {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(
                                            "Thor",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(streaming)
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            label = { Text("Pesan ke Thor di komputer") },
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = {
                            vm.send(draft)
                            draft = ""
                        }) { Text("Kirim") }
                    }
                }
            }
        }
    }
}
