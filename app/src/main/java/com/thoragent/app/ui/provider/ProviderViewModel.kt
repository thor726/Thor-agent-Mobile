package com.thoragent.app.ui.provider

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.thoragent.app.core.provider.ProviderLevels
import com.thoragent.app.data.db.ProviderProfileEntity
import com.thoragent.app.runtime.ThorRuntime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EditState(
    val editingId: Long? = null,   // null = profil baru
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",       // kosong saat edit = pertahankan yang tersimpan
    val model: String = "",
    val temperature: Double = ProviderLevels.temperature(ProviderLevels.DEFAULT),
    val maxTokens: Int = ProviderLevels.maxTokens(ProviderLevels.DEFAULT),
    val streaming: Boolean = true,
    val setDefault: Boolean = true,
    /** True = custom provider (alamat diisi pengguna); false = preset. */
    val custom: Boolean = false,
    /** Label pilihan yang sedang diisi ("ThorHub", "Custom provider", …). */
    val choiceLabel: String = ""
)

class ProviderViewModel(app: Application) : AndroidViewModel(app) {

    private val rt = ThorRuntime.runtime(app)

    val profiles: StateFlow<List<ProviderProfileEntity>> =
        rt.providers.observeProfiles()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _edit = MutableStateFlow(EditState())
    val edit: StateFlow<EditState> = _edit.asStateFlow()

    private val _testResult = MutableStateFlow<String?>(null)
    val testResult: StateFlow<String?> = _testResult.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _liveModels = MutableStateFlow<List<String>>(emptyList())
    val liveModels: StateFlow<List<String>> = _liveModels.asStateFlow()

    private val _balance = MutableStateFlow<com.thoragent.app.core.provider.ThorHub.Balance?>(null)
    val balance: StateFlow<com.thoragent.app.core.provider.ThorHub.Balance?> = _balance.asStateFlow()

    private val _balanceMsg = MutableStateFlow<String?>(null)
    val balanceMsg: StateFlow<String?> = _balanceMsg.asStateFlow()

    fun newProfile() {
        _edit.value = EditState(setDefault = profiles.value.isEmpty())
        _testResult.value = null
    }

    fun editProfile(p: ProviderProfileEntity) {
        _edit.value = EditState(
            editingId = p.id,
            name = p.name,
            baseUrl = p.baseUrl,
            apiKey = "", // jangan tampilkan key tersimpan
            model = p.model,
            temperature = ProviderLevels.normalizedTemperature(p.temperature),
            maxTokens = ProviderLevels.normalizedMaxTokens(p.maxTokens),
            streaming = p.streaming,
            setDefault = p.isDefault,
            custom = com.thoragent.app.core.provider.ModelCatalog.PRESETS
                .none { it.baseUrl == p.baseUrl },
            choiceLabel = p.name
        )
        _testResult.value = null
    }

    fun updateEdit(transform: (EditState) -> EditState) {
        _edit.value = transform(_edit.value)
    }

    /** Terapkan preset cepat (OpenRouter, OpenAI, Groq, lokal…) —
     *  TANPA model default: bidang model dibiarkan kosong supaya user
     *  wajib memilih dari daftar hidup endpoint (hemat saldo, tidak
     *  salah-salah model yang tidak ada di provider). */
    fun applyPreset(preset: com.thoragent.app.core.provider.ModelCatalog.Companion.ProviderPreset) {
        _edit.value = _edit.value.copy(
            baseUrl = preset.baseUrl,
            model = "",
            name = preset.label,
            custom = false,
            choiceLabel = preset.label
        )
        _testResult.value = null
        _liveModels.value = emptyList()
    }

    /** Custom provider: alamat + key milik pengguna, nama otomatis dari host. */
    fun startCustom() {
        _edit.value = _edit.value.copy(
            baseUrl = "",
            model = "",
            name = "",
            custom = true,
            choiceLabel = "Custom provider"
        )
        _testResult.value = null
        _liveModels.value = emptyList()
    }

    /** Ambil daftar model hidup dari endpoint /models provider pada formulir. */
    fun refreshLiveModels() {
        val e = _edit.value
        viewModelScope.launch {
            val savedKey = e.editingId?.let { rt.providers.get(it)?.apiKey } ?: ""
            val key = e.apiKey.ifBlank { savedKey }
            _liveModels.value = rt.modelCatalog.fetchLiveModels(e.baseUrl, key)
        }
    }

    /** Baca saldo ThorHub untuk formulir saat ini (key field atau tersimpan). */
    fun refreshBalance() {
        val e = _edit.value
        if (!com.thoragent.app.core.provider.ThorHub.isThorHub(e.baseUrl)) {
            _balance.value = null; _balanceMsg.value = null; return
        }
        viewModelScope.launch {
            val savedKey = e.editingId?.let { rt.providers.get(it)?.apiKey } ?: ""
            val key = e.apiKey.ifBlank { savedKey }
            if (key.isBlank()) {
                _balance.value = null
                _balanceMsg.value = "Isi API key ThorHub dulu untuk melihat saldo."
                return@launch
            }
            val b = com.thoragent.app.core.provider.ThorHub.fetchBalance(rt.ok, key)
            _balance.value = b
            _balanceMsg.value = if (b == null)
                "Saldo belum terbaca — periksa API key ThorHub Anda." else null
        }
    }

    fun save(onDone: () -> Unit) {
        val e = _edit.value
        if (e.baseUrl.isBlank() || e.model.isBlank()) return
        val name = e.name.ifBlank {
            com.thoragent.app.core.provider.ProviderNames.autoName(e.baseUrl)
        }
        viewModelScope.launch {
            rt.providers.save(
                existingId = e.editingId,
                name = name,
                baseUrl = e.baseUrl,
                apiKeyPlain = e.apiKey,
                model = e.model,
                temperature = ProviderLevels.normalizedTemperature(e.temperature),
                maxTokens = ProviderLevels.normalizedMaxTokens(e.maxTokens),
                streaming = e.streaming,
                setDefault = e.setDefault
            )
            withContext(kotlinx.coroutines.Dispatchers.Main) { onDone() }
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch { rt.providers.delete(id) }
    }

    fun setDefault(id: Long) {
        viewModelScope.launch { rt.providers.setDefault(id) }
    }

    fun testConnection() {
        val e = _edit.value
        viewModelScope.launch {
            _busy.value = true
            // key yang diuji: field bila diisi, kalau tidak key tersimpan (dekripsi saat itu juga)
            val savedKey = e.editingId?.let { rt.providers.get(it)?.apiKey } ?: ""
            val key = e.apiKey.ifBlank { savedKey }
            val res = rt.llm.testConnection(e.baseUrl, key)
            _testResult.value = res.let { (ok, msg) -> (if (ok) "OK" else "GAGAL: ") + msg }
            _busy.value = false
        }
    }
}
