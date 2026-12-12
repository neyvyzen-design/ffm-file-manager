package com.ffm.filemanager

import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.format.Formatter
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch

class MainActivity : AppCompatActivity() {

    data class Item(val doc: DocumentFile, val name: String, val size: Long)

    private val pkg = "com.dts.freefiremax"
    private val items = mutableListOf<Item>()
    private var dest: DocumentFile? = null
    private var destLabel = ""
    private var busy = false
    private val history = ArrayList<String>()

    private lateinit var prefs: SharedPreferences
    private lateinit var adapter: ArrayAdapter<String>
    private lateinit var tvDest: TextView
    private lateinit var tvSelected: TextView
    private lateinit var tvStatus: TextView
    private lateinit var progress: ProgressBar
    private lateinit var btns: List<Button>

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { u ->
            DocumentFile.fromSingleUri(this, u)?.let { addItem(it) }
        }
        updateSummary()
    }

    private val pickSource = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        val tree = DocumentFile.fromTreeUri(this, uri)
        val files = try { tree?.listFiles()?.filter { it.isFile } ?: emptyList() } catch (e: SecurityException) { emptyList() }
        if (files.isEmpty()) toast("Folder kosong atau tidak bisa dibaca") else files.forEach { addItem(it) }
        updateSummary()
    }

    private val pickDest = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) handleDest(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = getSharedPreferences("ffm", MODE_PRIVATE)

        tvDest = findViewById(R.id.tvDest)
        tvSelected = findViewById(R.id.tvSelected)
        tvStatus = findViewById(R.id.tvStatus)
        progress = findViewById(R.id.progress)
        btns = listOf(R.id.btnPickFiles, R.id.btnPickSource, R.id.btnPickDest, R.id.btnMove, R.id.btnCopy)
            .map { findViewById<Button>(it) }

        history.addAll((prefs.getString("h", "") ?: "").split("\n").filter { it.isNotBlank() })
        adapter = ArrayAdapter(this, R.layout.item_history, history)
        findViewById<ListView>(R.id.listHistory).adapter = adapter

        findViewById<Button>(R.id.btnPickFiles).setOnClickListener { pickFiles.launch(arrayOf("*/*")) }
        findViewById<Button>(R.id.btnPickSource).setOnClickListener { pickSource.launch(null) }
        findViewById<Button>(R.id.btnPickDest).setOnClickListener { pickDestination() }
        findViewById<Button>(R.id.btnMove).setOnClickListener { start(true) }
        findViewById<Button>(R.id.btnCopy).setOnClickListener { start(false) }
        findViewById<TextView>(R.id.tvHelp).setOnClickListener { showHelp() }

        restoreDest()
        updateSummary()
    }

    // ---------- Pemilihan file ----------

    private fun addItem(doc: DocumentFile) {
        val name = doc.name ?: return
        if (items.none { it.doc.uri == doc.uri }) items.add(Item(doc, name, doc.length()))
    }

    private fun updateSummary() {
        tvSelected.text = if (items.isEmpty()) "Belum ada file dipilih"
        else "${items.size} file • ${fmt(items.sumOf { it.size })}"
        tvDest.text = if (dest == null)
            "Tujuan: belum dipilih\nTarget: Android/data/$pkg/files/"
        else "Tujuan: $destLabel ✔"
    }

    private fun fmt(bytes: Long) = Formatter.formatShortFileSize(this, bytes)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---------- Folder tujuan ----------

    private fun pickDestination() {
        val initial = DocumentsContract.buildTreeDocumentUri(
            "com.android.externalstorage.documents", "primary:Android/data/$pkg"
        )
        try { pickDest.launch(initial) } catch (e: Exception) { pickDest.launch(null) }
    }

    private fun restoreDest() {
        val saved = prefs.getString("dest", null) ?: return
        val uri = Uri.parse(saved)
        val granted = contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        if (!granted) return
        dest = resolveDest(uri)
        destLabel = prefs.getString("destLabel", "") ?: ""
        if (dest == null) prefs.edit().remove("dest").apply()
    }

    private fun handleDest(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) { /* beberapa provider tidak mendukung persist */ }

        val resolved = resolveDest(uri)
        if (resolved != null) {
            setDest(uri, resolved, "Android/data/$pkg/files/")
        } else {
            AlertDialog.Builder(this)
                .setTitle("Folder tujuan tidak sesuai")
                .setMessage(
                    "Folder yang dipilih bukan Android/data/$pkg/files, atau folder itu belum ada / " +
                    "tidak bisa ditulis.\n\nPastikan Free Fire MAX sudah dibuka minimal sekali agar folder dibuat.\n\n" +
                    "Anda bisa memakai folder ini sebagai tujuan sementara (mis. Download/FFM), lalu " +
                    "pindahkan manual dengan File Manager bawaan."
                )
                .setPositiveButton("Pakai folder ini") { _, _ ->
                    DocumentFile.fromTreeUri(this, uri)?.takeIf { it.canWrite() }?.let {
                        setDest(uri, it, it.name ?: "folder pilihan")
                    } ?: toast("Folder ini tidak bisa ditulis")
                }
                .setNegativeButton("Tutup", null)
                .show()
        }
    }

    private fun setDest(uri: Uri, doc: DocumentFile, label: String) {
        dest = doc
        destLabel = label
        prefs.edit().putString("dest", uri.toString()).putString("destLabel", label).apply()
        updateSummary()
    }

    /** Mengembalikan folder ".../files" bila URI yang dipilih adalah Android, Android/data, paket, atau files itu sendiri. */
    private fun resolveDest(uri: Uri): DocumentFile? {
        val root = DocumentFile.fromTreeUri(this, uri) ?: return null
        val path = try {
            DocumentsContract.getTreeDocumentId(uri).substringAfter(':').trim('/')
        } catch (e: Exception) { return null }
        return try {
            when (path) {
                "Android/data/$pkg/files" -> root
                "Android/data/$pkg" -> root.findFile("files")
                "Android/data" -> root.findFile(pkg)?.findFile("files")
                "Android" -> root.findFile("data")?.findFile(pkg)?.findFile("files")
                else -> null
            }?.takeIf { it.isDirectory && it.canWrite() }
        } catch (e: SecurityException) { null }
    }

    private fun showHelp() {
        AlertDialog.Builder(this)
            .setTitle("Jika Android/data diblokir")
            .setMessage(
                "Android 11+ sering memblokir pemilih folder sistem untuk Android/data (tombol \"Gunakan folder ini\" " +
                "nonaktif). Aplikasi ini tidak memakai root/Shizuku/ADB, jadi hal ini tidak bisa ditembus. " +
                "Hasilnya bisa berbeda di tiap perangkat.\n\n" +
                "Cara legal:\n" +
                "1. Di aplikasi ini, pilih folder tujuan lain (mis. Download/FFM) lalu SALIN file ke sana.\n" +
                "2. Buka aplikasi File Manager bawaan MIUI (Pengelola File), buka folder tadi.\n" +
                "3. Tahan file → Salin/Pindah → buka Android/data/$pkg/files → Tempel. " +
                "File Manager MIUI umumnya punya izin sendiri untuk folder ini.\n" +
                "4. Pastikan Free Fire MAX sudah dibuka sekali agar folder files ada."
            )
            .setPositiveButton("Mengerti", null)
            .show()
    }

    // ---------- Proses transfer ----------

    private fun setBusy(b: Boolean) {
        busy = b
        btns.forEach { it.isEnabled = !b }
    }

    private fun start(move: Boolean) {
        if (busy) return
        if (items.isEmpty()) { toast("Pilih file terlebih dahulu"); return }
        val d = dest
        if (d == null) { toast("Pilih folder tujuan terlebih dahulu"); pickDestination(); return }
        val ok = try { d.exists() && d.canWrite() } catch (e: SecurityException) { false }
        if (!ok) {
            dest = null; updateSummary()
            toast("Akses ke folder tujuan hilang/ditolak. Pilih ulang.")
            showHelp(); return
        }

        val list = items.take(15).joinToString("\n") { "• ${it.name} (${fmt(it.size)})" } +
            if (items.size > 15) "\n… dan ${items.size - 15} file lain" else ""
        AlertDialog.Builder(this)
            .setTitle(if (move) "Pindahkan file?" else "Salin file?")
            .setMessage(
                "${items.size} file, total ${fmt(items.sumOf { it.size })}\nTujuan: $destLabel\n\n$list" +
                if (move) "\n\nFile sumber hanya dihapus setelah file tujuan selesai ditulis dan diverifikasi." else ""
            )
            .setPositiveButton(if (move) "Pindahkan" else "Salin") { _, _ -> run(move, d) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun run(move: Boolean, dir: DocumentFile) {
        setBusy(true)
        progress.progress = 0
        val batch = items.toList()
        val totalBytes = batch.sumOf { it.size }.coerceAtLeast(1)
        val verb = if (move) "Pindah" else "Salin"

        Thread {
            var doneBefore = 0L
            var ok = 0; var fail = 0; var skipped = 0
            var policy = 0 // 0 tanya, 3 timpa semua, 4 lewati semua
            var lastUi = 0L
            val finished = mutableListOf<Item>()

            loop@ for ((idx, item) in batch.withIndex()) {
                runOnUiThread { tvStatus.text = "(${idx + 1}/${batch.size}) ${item.name}" }
                var target = item.name
                var overwrite = false

                if (dir.findFile(item.name) != null) {
                    val choice = if (policy != 0) policy else askConflict(item.name)
                    if (choice >= 3) policy = choice
                    when (choice) {
                        0, 3 -> overwrite = true
                        2 -> target = uniqueName(dir, item.name)
                        else -> {
                            skipped++; doneBefore += item.size
                            log("⏭ Lewati: ${item.name}")
                            continue@loop
                        }
                    }
                }

                try {
                    copyVerified(item.doc, dir, target, overwrite) { n ->
                        doneBefore += n
                        val now = System.currentTimeMillis()
                        if (now - lastUi > 250) {
                            lastUi = now
                            val p = (doneBefore * 1000 / totalBytes).toInt()
                            runOnUiThread { progress.progress = p }
                        }
                    }
                    ok++
                    if (move) {
                        val deleted = try { item.doc.delete() } catch (e: Exception) { false }
                        if (deleted) finished.add(item)
                        log(if (deleted) "✔ $verb: $target (${fmt(item.size)})"
                            else "✔ Disalin: $target, tetapi file sumber tidak bisa dihapus")
                    } else {
                        finished.add(item)
                        log("✔ Salin: $target (${fmt(item.size)})")
                    }
                } catch (e: Exception) {
                    fail++
                    val reason = explain(e)
                    log("✘ ${item.name}: $reason")
                    if (reason == "penyimpanan penuh") break@loop
                }
            }

            runOnUiThread {
                items.removeAll { f -> finished.any { it.doc.uri == f.doc.uri } }
                progress.progress = 1000
                tvStatus.text = "Selesai"
                setBusy(false)
                updateSummary()
                val msg = "Berhasil: $ok\nGagal: $fail\nDilewati: $skipped"
                toast(if (fail == 0) "Proses berhasil" else "Selesai dengan $fail kegagalan")
                AlertDialog.Builder(this)
                    .setTitle(if (fail == 0) "Berhasil" else "Selesai dengan masalah")
                    .setMessage(msg + if (fail > 0) "\n\nLihat riwayat untuk detail." else "")
                    .setPositiveButton("OK", null).show()
            }
        }.start()
    }

    /** Tulis ke file sementara, verifikasi ukuran, lalu ganti nama ke nama akhir. */
    private fun copyVerified(
        src: DocumentFile, dir: DocumentFile, target: String, overwrite: Boolean, onBytes: (Long) -> Unit
    ) {
        val tmpName = "$target.ffmtmp"
        dir.findFile(tmpName)?.delete()
        val tmp = dir.createFile("application/octet-stream", tmpName)
            ?: throw IOException("Tidak bisa membuat file di folder tujuan")
        try {
            val input = contentResolver.openInputStream(src.uri) ?: throw IOException("Tidak bisa membaca file sumber")
            val output = contentResolver.openOutputStream(tmp.uri, "w") ?: throw IOException("Tidak bisa menulis ke tujuan")
            input.use { i ->
                output.use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        onBytes(n.toLong())
                    }
                    o.flush()
                }
            }
            if (tmp.length() != src.length()) throw IOException("Verifikasi ukuran gagal")
            if (overwrite) dir.findFile(target)?.delete()
            if (!tmp.renameTo(target)) throw IOException("Gagal mengganti nama file sementara")
        } catch (e: Exception) {
            try { tmp.delete() } catch (_: Exception) {}
            throw e
        }
    }

    private fun explain(e: Exception): String = when {
        e is SecurityException -> "izin ditolak oleh Android"
        e.message?.contains("ENOSPC") == true || e.message?.contains("No space", true) == true -> "penyimpanan penuh"
        else -> e.message ?: "kesalahan tidak dikenal"
    }

    private fun uniqueName(dir: DocumentFile, name: String): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 1
        while (dir.findFile("$base ($n)$ext") != null) n++
        return "$base ($n)$ext"
    }

    private fun askConflict(name: String): Int {
        var result = 1
        val latch = CountDownLatch(1)
        runOnUiThread {
            AlertDialog.Builder(this)
                .setTitle("File sudah ada: $name")
                .setCancelable(false)
                .setItems(arrayOf("Timpa", "Lewati", "Simpan dengan nama baru", "Timpa semua", "Lewati semua")) { _, w ->
                    result = w; latch.countDown()
                }.show()
        }
        latch.await()
        return result
    }

    private fun log(line: String) {
        val stamp = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date())
        runOnUiThread {
            history.add(0, "$stamp  $line")
            while (history.size > 100) history.removeAt(history.size - 1)
            prefs.edit().putString("h", history.joinToString("\n")).apply()
            adapter.notifyDataSetChanged()
        }
    }
}
