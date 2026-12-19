package com.thoragent.app.ui.remote

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import com.thoragent.app.core.push.PushPrefs
import com.thoragent.app.core.push.PushProtocol
import com.thoragent.app.core.push.ThorFirebaseMessagingService
import com.thoragent.app.core.push.ThorPush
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
 * Provider bebas diatur di komputer; HP hanya memilih. Tahap 2:
 * notifikasi push FCM lewat relay Thor (pairing di kartu notifikasi;
 * wake generik tanpa isi pesan). Push butuh google-services.json dari
 * project Firebase pemilik + relay hidup — status UI jujur soal itu.
 */
class RemoteViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("thor_remote", 0)
    private val pushStore =
        app.getSharedPreferences(ThorFirebaseMessagingService.PUSH_PREFS, 0)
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

    // ---- Push FCM tahap 2 ----
    val firebaseConfigured = MutableStateFlow(ThorPush.isFirebaseConfigured(app))
    val pushBusy = MutableStateFlow(false)
    /** null = status pairing push belum diketahui dari gateway. */
    val pushPaired = MutableStateFlow<Boolean?>(null)
    val pushMessage = MutableStateFlow(
        if (firebaseConfigured.value) {
            "Push belum dicek ke gateway."
        } else {
            ThorPush.WAITING_CONFIG_MESSAGE
        }
    )
    val relayUrl = MutableStateFlow(
        PushProtocol.normalizeRelayUrl(
            pushStore.getString(
                ThorFirebaseMessagingService.KEY_RELAY_URL,
                PushProtocol.DEFAULT_RELAY_URL
            )
        )
    )
    val pushPrefs = MutableStateFlow(
        PushPrefs(
            message = pushStore.getBoolean(ThorFirebaseMessagingService.KEY_PREF_MESSAGE, true),
            cron = pushStore.getBoolean(ThorFirebaseMessagingService.KEY_PREF_CRON, true)
        )
    )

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
                refreshPushStatus()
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

    // ---- Push FCM tahap 2 ----

    private fun persistPushLocal(paired: Boolean? = null) {
        val editor = pushStore.edit()
            .putString(ThorFirebaseMessagingService.KEY_RELAY_URL, relayUrl.value)
            .putBoolean(ThorFirebaseMessagingService.KEY_PREF_MESSAGE, pushPrefs.value.message)
            .putBoolean(ThorFirebaseMessagingService.KEY_PREF_CRON, pushPrefs.value.cron)
        if (paired != null) {
            editor.putBoolean(ThorFirebaseMessagingService.KEY_PAIRED, paired)
        }
        editor.apply()
    }

    fun refreshPushStatus() {
        firebaseConfigured.value = ThorPush.isFirebaseConfigured(getApplication<Application>())
        if (!firebaseConfigured.value) {
            pushMessage.value = ThorPush.WAITING_CONFIG_MESSAGE
        }
        val gw = gateway ?: return
        viewModelScope.launch {
            try {
                val status = gw.pushStatus()
                pushPaired.value = status.paired
                relayUrl.value = status.relayUrl
                pushPrefs.value = status.prefs
                persistPushLocal(paired = status.paired)
                if (firebaseConfigured.value) {
                    pushMessage.value = if (status.paired) {
                        "Push aktif lewat relay ${status.relayUrl}."
                    } else {
                        "Push belum diaktifkan untuk HP ini."
                    }
                }
            } catch (e: Exception) {
                // Endpoint belum ada / gateway lama: jujur, jangan klaim aktif.
                pushPaired.value = null
                if (firebaseConfigured.value) {
                    pushMessage.value = "Status push belum terbaca dari gateway: ${e.message}"
                }
            }
        }
    }

    /** Aktifkan push: ambil token FCM lalu pairing ke gateway. */
    fun enablePush(rawRelayUrl: String) {
        val gw = gateway
        if (gw == null) {
            pushMessage.value = "Sambungkan dulu ke Thor di komputer."
            return
        }
        relayUrl.value = PushProtocol.normalizeRelayUrl(rawRelayUrl)
        persistPushLocal()
        viewModelScope.launch {
            pushBusy.value = true
            try {
                val token = ThorPush.fcmToken(getApplication<Application>())
                pushStore.edit()
                    .putString(ThorFirebaseMessagingService.KEY_FCM_TOKEN, token)
                    .apply()
                val status = gw.pushPair(
                    fcmToken = token,
                    relayUrl = relayUrl.value,
                    deviceName = ThorFirebaseMessagingService.deviceName(),
                    prefs = pushPrefs.value
                )
                pushPaired.value = status.paired
                relayUrl.value = status.relayUrl
                pushPrefs.value = status.prefs
                persistPushLocal(paired = status.paired)
                pushMessage.value = if (status.paired) {
                    "Push aktif lewat relay ${status.relayUrl}. " +
                        "Notifikasi generik; isi pesan tetap diambil dari komputer."
                } else {
                    "Gateway belum mengonfirmasi pairing push."
                }
            } catch (e: Exception) {
                pushMessage.value = "Gagal mengaktifkan push: ${e.message}"
            } finally {
                pushBusy.value = false
            }
        }
    }

    /** Ubah preferensi; bila sudah pairing, langsung PUT ke gateway. */
    fun setPushPrefs(newPrefs: PushPrefs) {
        pushPrefs.value = newPrefs
        persistPushLocal()
        val gw = gateway ?: return
        if (pushPaired.value != true) return
        viewModelScope.launch {
            pushBusy.value = true
            try {
                gw.pushPrefs(newPrefs)
                pushMessage.value = "Preferensi notifikasi tersimpan."
            } catch (e: Exception) {
                pushMessage.value = "Preferensi belum tersimpan di gateway: ${e.message}"
            } finally {
                pushBusy.value = false
            }
        }
    }

    fun testPush() {
        val gw = gateway
        if (gw == null) {
            pushMessage.value = "Sambungkan dulu ke Thor di komputer."
            return
        }
        viewModelScope.launch {
            pushBusy.value = true
            try {
                gw.pushTest()
                pushMessage.value =
                    "Tes dikirim lewat relay — notifikasi tes seharusnya sampai sebentar lagi."
            } catch (e: Exception) {
                pushMessage.value = "Tes push gagal: ${e.message}"
            } finally {
                pushBusy.value = false
            }
        }
    }

    fun unpairPush() {
        val gw = gateway
        if (gw == null) {
            pushMessage.value = "Sambungkan dulu ke Thor di komputer."
            return
        }
        viewModelScope.launch {
            pushBusy.value = true
            try {
                gw.pushUnpair()
                pushPaired.value = false
                persistPushLocal(paired = false)
                pushMessage.value = "Pairing push diputus. HP ini tidak lagi menerima wake."
            } catch (e: Exception) {
                pushMessage.value = "Gagal memutus pairing push: ${e.message}"
            } finally {
                pushBusy.value = false
            }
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
    val firebaseConfigured by vm.firebaseConfigured.collectAsState()
    val pushBusy by vm.pushBusy.collectAsState()
    val pushPaired by vm.pushPaired.collectAsState()
    val pushMessage by vm.pushMessage.collectAsState()
    val relayUrl by vm.relayUrl.collectAsState()
    val pushPrefs by vm.pushPrefs.collectAsState()

    var address by remember { mutableStateOf(vm.address.value) }
    var token by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var showModels by remember { mutableStateOf(false) }
    var showPushSheet by remember { mutableStateOf(false) }
    var relayDraft by remember { mutableStateOf(vm.relayUrl.value) }

    // Izin notifikasi diminta saat mengaktifkan push (Android 13+).
    val pushPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { vm.enablePush(relayDraft) }
    fun enablePushWithPermission() {
        val needsPermission = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pushPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.enablePush(relayDraft)
        }
    }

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
                // Kartu notifikasi push (ThorHub hitam-lime).
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF141414)),
                    border = BorderStroke(1.dp, Color(0xFFA3E635))
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Notifikasi push",
                                style = MaterialTheme.typography.titleSmall,
                                color = Color(0xFFA3E635)
                            )
                            TextButton(onClick = {
                                relayDraft = relayUrl
                                vm.refreshPushStatus()
                                showPushSheet = true
                            }) { Text("Atur") }
                        }
                        Text(
                            when {
                                !firebaseConfigured -> ThorPush.WAITING_CONFIG_MESSAGE
                                pushPaired == true -> "Aktif lewat relay $relayUrl."
                                pushPaired == false -> "Belum aktif untuk HP ini."
                                else -> pushMessage
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFF5F5F5)
                        )
                    }
                }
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

    if (showPushSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPushSheet = false },
            containerColor = Color(0xFF0A0A0A)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "Notifikasi push Thor",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color(0xFFA3E635)
                )
                Text(
                    "Saat Thor di komputer selesai menjawab, HP menerima " +
                        "pemberitahuan generik lewat relay Thor. Isi pesan " +
                        "tidak ikut dikirim — ketuk notifikasi untuk membuka " +
                        "tab Komputer dan membaca langsung dari gateway.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFF5F5F5)
                )
                Text(
                    pushMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFA3A3A3)
                )
                OutlinedTextField(
                    value = relayDraft,
                    onValueChange = { relayDraft = it },
                    label = { Text("Alamat relay") },
                    placeholder = { Text(PushProtocol.DEFAULT_RELAY_URL) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Pesan selesai", color = Color(0xFFF5F5F5))
                    Switch(
                        checked = pushPrefs.message,
                        onCheckedChange = {
                            vm.setPushPrefs(pushPrefs.copy(message = it))
                        }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Tugas terjadwal (cron)", color = Color(0xFFF5F5F5))
                    Switch(
                        checked = pushPrefs.cron,
                        onCheckedChange = {
                            vm.setPushPrefs(pushPrefs.copy(cron = it))
                        }
                    )
                }
                Button(
                    onClick = { enablePushWithPermission() },
                    enabled = !pushBusy && firebaseConfigured,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        when {
                            pushBusy -> "Memproses…"
                            pushPaired == true -> "Aktifkan ulang / ganti relay"
                            else -> "Aktifkan push di HP ini"
                        }
                    )
                }
                if (!firebaseConfigured) {
                    Text(
                        ThorPush.WAITING_CONFIG_MESSAGE,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFB74D)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { vm.refreshPushStatus() },
                        enabled = !pushBusy
                    ) { Text("Cek status") }
                    OutlinedButton(
                        onClick = { vm.testPush() },
                        enabled = !pushBusy && pushPaired == true
                    ) { Text("Kirim tes") }
                    OutlinedButton(
                        onClick = { vm.unpairPush() },
                        enabled = !pushBusy && pushPaired == true
                    ) { Text("Putuskan") }
                }
                Text(
                    "Batas jujur: push hanya bekerja bila build memuat " +
                        "google-services.json dari project Firebase pemilik " +
                        "dan relay di alamat di atas hidup.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFA3A3A3)
                )
            }
        }
    }
}
