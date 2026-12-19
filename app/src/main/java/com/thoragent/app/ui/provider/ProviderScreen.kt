package com.thoragent.app.ui.provider

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import com.thoragent.app.core.provider.ModelCatalog
import com.thoragent.app.core.provider.ProviderLevel
import com.thoragent.app.core.provider.ProviderLevels
import com.thoragent.app.core.provider.ProviderNames
import com.thoragent.app.core.provider.ThorHub
import com.thoragent.app.ui.icons.ThorIcons
import com.thoragent.app.ui.theme.ThorAmber
import com.thoragent.app.ui.theme.ThorErr
import com.thoragent.app.ui.theme.ThorGold
import com.thoragent.app.ui.theme.ThorOk
import com.thoragent.app.ui.theme.ThorTextSecondary

/**
 * Provider — alur sama seperti `thor model` / `thor setup` di Thor Agent:
 * 1) daftar provider tersimpan, 2) "Tambah provider" → pilih provider
 * berlabel manusia (ThorHub satu opsi, provider lain bebas, custom
 * provider eksplisit), 3) isi API key (custom: alamat + key), 4) pilih
 * model dari daftar live provider itu, 5) Low/Medium/High, Simpan.
 * Tidak ada lagi formulir teknis (Nama profil/Base URL/Streaming) yang
 * selalu tampil membingungkan.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProviderScreen(nav: NavHostController) {
    val vm: ProviderViewModel = viewModel()
    val profiles by vm.profiles.collectAsState()
    val edit by vm.edit.collectAsState()
    val testResult by vm.testResult.collectAsState()
    val busy by vm.busy.collectAsState()
    val liveModels by vm.liveModels.collectAsState()
    val balance by vm.balance.collectAsState()
    val balanceMsg by vm.balanceMsg.collectAsState()
    var step by remember { mutableStateOf(Step.List) }
    var showModelPicker by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (step) {
                            Step.List -> "Provider"
                            Step.Choose -> "Pilih provider"
                            Step.Form -> edit.choiceLabel.ifBlank { "Provider" }
                        }
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (step == Step.List) nav.popBackStack() else step = Step.List
                    }) { Icon(ThorIcons.ArrowBack, "Kembali") }
                }
            )
        }
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (step) {
                Step.List -> {
                    item {
                        Text(
                            "Provider bebas, kunci milik Anda sendiri. ThorHub cuma satu opsi.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ThorTextSecondary
                        )
                    }
                    if (profiles.isEmpty()) {
                        item {
                            Text(
                                "Belum ada provider. Tambah satu untuk mulai chat.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                    items(profiles, key = { it.id }) { p ->
                        Card(
                            Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = if (p.isDefault)
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(ThorIcons.Key, null, tint = ThorGold)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(p.name, style = MaterialTheme.typography.titleSmall)
                                        if (p.isDefault) {
                                            Spacer(Modifier.width(6.dp))
                                            Surface(
                                                shape = RoundedCornerShape(50),
                                                color = ThorOk.copy(alpha = 0.15f)
                                            ) {
                                                Text(
                                                    "dipakai",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ThorOk,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        if (p.model.isBlank()) "model belum dipilih" else p.model,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ThorTextSecondary
                                    )
                                    Text(
                                        ProviderNames.shortUrl(p.baseUrl),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ThorTextSecondary
                                    )
                                }
                                if (!p.isDefault) {
                                    OutlinedButton(onClick = { vm.setDefault(p.id) }) {
                                        Text("Pakai")
                                    }
                                }
                                IconButton(onClick = { vm.editProfile(p); step = Step.Form }) {
                                    Icon(ThorIcons.Edit, "Ubah")
                                }
                                IconButton(onClick = { vm.delete(p.id) }) {
                                    Icon(ThorIcons.Delete, "Hapus", tint = ThorErr)
                                }
                            }
                        }
                    }
                    item {
                        Button(
                            onClick = { vm.newProfile(); step = Step.Choose },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Tambah provider") }
                    }
                }

                Step.Choose -> {
                    item {
                        Text(
                            "Pilih providernya. Setelah itu tinggal isi API key dan pilih model.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ThorTextSecondary
                        )
                    }
                    items(ModelCatalog.PRESETS, key = { it.label }) { preset ->
                        ChoiceRow(
                            title = preset.label,
                            subtitle = ProviderNames.shortUrl(preset.baseUrl)
                        ) { vm.applyPreset(preset); step = Step.Form }
                    }
                    item {
                        ChoiceRow(
                            title = "Custom provider",
                            subtitle = "Alamat server sendiri (URL + API key)"
                        ) { vm.startCustom(); step = Step.Form }
                    }
                }

                Step.Form -> {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (edit.custom) {
                                    OutlinedTextField(
                                        value = edit.baseUrl,
                                        onValueChange = { v -> vm.updateEdit { it.copy(baseUrl = v, model = "") } },
                                        label = { Text("Alamat provider (URL)") },
                                        placeholder = { Text("https://contoh.com/v1") },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    Text(
                                        ProviderNames.shortUrl(edit.baseUrl),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ThorTextSecondary
                                    )
                                }
                                OutlinedTextField(
                                    value = edit.apiKey,
                                    onValueChange = { v -> vm.updateEdit { it.copy(apiKey = v) } },
                                    label = {
                                        Text(if (edit.editingId == null) "API key" else "API key (kosong = tetap)")
                                    },
                                    visualTransformation = PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth(),
                                    supportingText = {
                                        Text("Kunci Anda sendiri, disimpan terenkripsi di HP ini.")
                                    }
                                )

                                // Model: pilih dari daftar live provider ini.
                                Text("Model", style = MaterialTheme.typography.labelMedium)
                                if (edit.model.isBlank()) {
                                    Text(
                                        "Belum dipilih. Muat daftar model dari provider ini lalu pilih satu.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ThorTextSecondary
                                    )
                                } else {
                                    Text(edit.model, style = MaterialTheme.typography.bodyMedium)
                                }
                                OutlinedButton(
                                    onClick = { vm.refreshLiveModels(); showModelPicker = true },
                                    enabled = edit.baseUrl.isNotBlank()
                                ) { Text(if (edit.model.isBlank()) "Pilih model" else "Ganti model") }

                                if (ThorHub.isThorHub(edit.baseUrl)) {
                                    Card(Modifier.fillMaxWidth()) {
                                        Column(
                                            Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text("Saldo ThorHub", style = MaterialTheme.typography.titleSmall, color = ThorGold)
                                            balance?.lines()?.forEach { line ->
                                                Text(line, style = MaterialTheme.typography.bodySmall)
                                            }
                                            balanceMsg?.let {
                                                Text(it, style = MaterialTheme.typography.bodySmall, color = ThorTextSecondary)
                                            }
                                            OutlinedButton(onClick = { vm.refreshBalance() }) {
                                                Text("Lihat saldo")
                                            }
                                            Text(
                                                "Top-up: " + ThorHub.TOPUP_URL,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ThorTextSecondary
                                            )
                                        }
                                    }
                                }

                                Text("Kreativitas jawaban", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    "Low tepat dan konsisten, Medium seimbang, High lebih kreatif.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ThorTextSecondary
                                )
                                ProviderLevelPicker(
                                    selected = ProviderLevels.temperatureLevel(edit.temperature),
                                    onPick = { level ->
                                        vm.updateEdit { it.copy(temperature = ProviderLevels.temperature(level)) }
                                    }
                                )
                                Text("Panjang balasan", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    "Low hemat, Medium seimbang, High untuk tugas panjang.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ThorTextSecondary
                                )
                                ProviderLevelPicker(
                                    selected = ProviderLevels.maxTokensLevel(edit.maxTokens),
                                    onPick = { level ->
                                        vm.updateEdit { it.copy(maxTokens = ProviderLevels.maxTokens(level)) }
                                    }
                                )

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { vm.testConnection() },
                                        enabled = !busy && edit.baseUrl.isNotBlank()
                                    ) { Text(if (busy) "Menguji…" else "Uji koneksi") }
                                    Button(
                                        onClick = { vm.save { step = Step.List } },
                                        enabled = edit.baseUrl.isNotBlank() && edit.model.isNotBlank()
                                    ) { Text("Simpan") }
                                }
                                testResult?.let {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            if (it.startsWith("OK")) ThorIcons.CheckCircle else ThorIcons.ErrorOutline,
                                            null,
                                            tint = if (it.startsWith("OK")) ThorOk else ThorErr,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            it,
                                            color = if (it.startsWith("OK")) ThorOk else ThorErr,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showModelPicker) {
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { showModelPicker = false }) {
            ModelPickerForm(
                live = liveModels,
                onPick = {
                    vm.updateEdit { e -> e.copy(model = it) }
                    showModelPicker = false
                }
            )
        }
    }
}

private enum class Step { List, Choose, Form }

@Composable
private fun ChoiceRow(title: String, subtitle: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable { onClick() }) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ThorIcons.Cloud, null, tint = ThorGold)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = ThorTextSecondary)
            }
        }
    }
}

@Composable
private fun ModelPickerForm(
    live: List<String>,
    onPick: (String) -> Unit
) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 20.dp)) {
        Text("Pilih model", style = MaterialTheme.typography.titleMedium)
        Text(
            "Daftar ini diambil langsung dari provider Anda, jadi modelnya pasti ada di sana.",
            style = MaterialTheme.typography.labelSmall, color = ThorTextSecondary
        )
        if (live.isEmpty()) {
            Text(
                "Daftar model belum termuat. Periksa alamat dan API key, lalu tutup dan " +
                    "tekan Pilih model lagi.",
                style = MaterialTheme.typography.labelSmall,
                color = ThorAmber,
                modifier = Modifier.padding(vertical = 10.dp)
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(live.take(200), key = { "l" + it }) { id ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().clickable { onPick(id) }
                ) {
                    Text(
                        id,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ProviderLevelPicker(
    selected: ProviderLevel,
    onPick: (ProviderLevel) -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ProviderLevel.entries.forEach { level ->
            FilterChip(
                selected = selected == level,
                onClick = { onPick(level) },
                label = { Text(level.label) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}
