package com.thoragent.app.core.diag

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException

/**
 * Pesan kesalahan bahasa manusia.
 *
 * Bug lapangan (2026-12-19): chat berhenti di tool terminal dan toast
 * menampilkan "kesalahan: i3.d" — pesan exception mentah yang sudah
 * ter-obfuscate R8 di build release. Pengguna tidak bisa berbuat apa-apa
 * dengan pesan seperti itu. Aturannya sekarang:
 * - pesan yang terbaca manusia (ada spasi, cukup panjang) diteruskan;
 * - pesan kriptik pendek tanpa spasi (nama kelas/metode ter-obfuscate,
 *   kode internal) diganti penjelasan jelas + langkah berikutnya;
 * - jenis exception umum (jaringan, timeout, izin, memori) dipetakan ke
 *   kalimat Indonesia yang menyebut penyebab dan tindakan.
 */
object FriendlyError {

    /** True bila pesan terlihat seperti artefak obfuscation/kode internal. */
    fun isCryptic(message: String?): Boolean {
        val m = message?.trim().orEmpty()
        if (m.isEmpty()) return true
        if (m.contains(' ')) return false
        // Satu token pendek tanpa spasi: "i3.d", "a.b", "x1" — bukan kalimat.
        return m.length <= 24
    }

    fun message(error: Throwable, context: String = "Operasi"): String {
        val cause = generateSequence(error) { it.cause }.lastOrNull() ?: error
        return when (cause) {
            is SocketTimeoutException, is TimeoutException ->
                "$context kehabisan waktu. Periksa koneksi lalu coba lagi."
            is UnknownHostException ->
                "$context gagal: alamat server tidak ditemukan. Periksa alamat provider/koneksi internet."
            is IOException ->
                "$context gagal karena jaringan. Periksa koneksi lalu coba lagi."
            is SecurityException ->
                "$context ditolak izin Android. Beri izin yang diminta lalu coba lagi."
            is OutOfMemoryError ->
                "$context kehabisan memori. Tutup aplikasi lain lalu coba lagi dengan perintah yang lebih kecil."
            else -> {
                val raw = cause.message
                if (!isCryptic(raw)) "$context gagal: $raw"
                else "$context gagal di dalam aplikasi. Coba lagi; bila berulang, " +
                    "perintah terakhir mungkin terlalu lama/berat untuk HP ini."
            }
        }
    }
}
