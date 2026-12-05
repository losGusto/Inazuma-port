#!/bin/bash
set -e
mkdir -p app/src/main/java/com/gustavo/inazuma
cat > settings.gradle.kts <<'EOF_FILE'
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "InazumaStrikers"
include(":app")
EOF_FILE
cat > build.gradle.kts <<'EOF_FILE'
plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
}
EOF_FILE
cat > gradle.properties <<'EOF_FILE'
org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8
android.useAndroidX=true
android.nonTransitiveRClass=true
EOF_FILE
cat > app/build.gradle.kts <<'EOF_FILE'
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.gustavo.inazuma"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.gustavo.inazuma"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "0.3"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("com.github.luben:zstd-jni:1.5.5-6@aar")
}
EOF_FILE
cat > app/src/main/AndroidManifest.xml <<'EOF_FILE'
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <application
        android:allowBackup="true"
        android:label="Inazuma Strikers"
        android:theme="@android:style/Theme.DeviceDefault.NoActionBar">

        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:screenOrientation="sensorLandscape"
            android:configChanges="orientation|screenSize|keyboardHidden">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

        <activity
            android:name=".GameActivity"
            android:exported="false"
            android:screenOrientation="sensorLandscape"
            android:configChanges="orientation|screenSize|keyboardHidden" />
    </application>
</manifest>
EOF_FILE
cat > app/src/main/java/com/gustavo/inazuma/MainActivity.kt <<'EOF_FILE'
package com.gustavo.inazuma

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.github.luben.zstd.ZstdInputStream
import java.io.ByteArrayInputStream
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// ---------------------------------------------------------------------------
// Leitor de .rvz (formato do Dolphin). Só lê os dados da partição do jogo.
// ---------------------------------------------------------------------------

private fun u32(b: ByteArray, o: Int): Long =
    ((b[o].toLong() and 255L) shl 24) or ((b[o + 1].toLong() and 255L) shl 16) or
        ((b[o + 2].toLong() and 255L) shl 8) or (b[o + 3].toLong() and 255L)

class RvzReader(private val ch: FileChannel) {

    class PartData(val firstSector: Long, val nSectors: Long, val groupIndex: Long)
    class Partition(val pds: List<PartData>)

    var chunkSize = 0L
    var compression = 0
    var discHead = ByteArray(0)
    val partitions = ArrayList<Partition>()

    private var groupTable = ByteArray(0)
    private var cacheIdx = -1L
    private var cacheData = ByteArray(0)

    private fun readAt(off: Long, len: Int): ByteArray {
        val bb = ByteBuffer.allocate(len)
        var pos = off
        while (bb.hasRemaining()) {
            val n = ch.read(bb, pos)
            if (n < 0) throw IOException("fim inesperado do arquivo (offset $pos)")
            pos += n
        }
        return bb.array()
    }

    private fun decomp(data: ByteArray): ByteArray = when (compression) {
        0 -> data
        5 -> ZstdInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
        else -> throw IOException("compressão tipo $compression não suportada (só zstd)")
    }

    fun open() {
        val h1 = readAt(0, 0x48)
        val isRvz = h1[0] == 'R'.code.toByte() && h1[1] == 'V'.code.toByte() &&
            h1[2] == 'Z'.code.toByte()
        if (!isRvz) {
            val head = String(h1, 0, 4, Charsets.ISO_8859_1)
            throw IOException("não é um .rvz (cabeçalho: $head)")
        }
        val discStructSize = u32(h1, 0x0C).toInt()
        val b2 = ByteBuffer.wrap(readAt(0x48, discStructSize))

        compression = b2.getInt(0x04)
        chunkSize = b2.getInt(0x0C).toLong() and 0xFFFFFFFFL
        discHead = ByteArray(0x80)
        b2.position(0x10)
        b2.get(discHead)

        val nPart = b2.getInt(0x90)
        val partEntrySize = b2.getInt(0x94)
        val partOff = b2.getLong(0x98)
        val pb = ByteBuffer.wrap(readAt(partOff, nPart * partEntrySize))
        for (i in 0 until nPart) {
            val base = i * partEntrySize + 0x10
            val list = ArrayList<PartData>()
            for (k in 0 until 2) {
                val o = base + k * 16
                val first = pb.getInt(o).toLong() and 0xFFFFFFFFL
                val n = pb.getInt(o + 4).toLong() and 0xFFFFFFFFL
                val gi = pb.getInt(o + 8).toLong() and 0xFFFFFFFFL
                if (n > 0) list.add(PartData(first, n, gi))
            }
            if (list.isNotEmpty()) partitions.add(Partition(list))
        }

        val nGroups = b2.getInt(0xC4)
        val groupOff = b2.getLong(0xC8)
        val groupSize = b2.getInt(0xD0)
        groupTable = decomp(readAt(groupOff, groupSize))
        if (groupTable.size != nGroups * 12) {
            throw IOException(
                "tabela de grupos com tamanho inesperado: ${groupTable.size} (esperado ${nGroups * 12})"
            )
        }
    }

    private fun groupData(idx: Long, expected: Int): ByteArray {
        if (idx == cacheIdx) return cacheData
        val e = (idx * 12).toInt()
        val dataOff = u32(groupTable, e) shl 2
        val sizeRaw = u32(groupTable, e + 4)
        val packed = u32(groupTable, e + 8)
        val compressed = (sizeRaw and 0x80000000L) != 0L
        val size = (sizeRaw and 0x7FFFFFFFL).toInt()

        var out: ByteArray
        if (size == 0) {
            out = ByteArray(expected)
        } else {
            var raw = readAt(dataOff, size)
            if (compressed) raw = decomp(raw)
            // listas de exceções (hashes) no começo de cada grupo
            val nLists = maxOf(1, (chunkSize / 0x200000L).toInt())
            var p = 0
            for (i in 0 until nLists) {
                val n = ((raw[p].toInt() and 0xFF) shl 8) or (raw[p + 1].toInt() and 0xFF)
                p += 2 + n * 22
            }
            if (!compressed) p = (p + 3) and 3.inv()
            out = if (packed != 0L) unpack(raw, p, expected) else raw.copyOfRange(p, raw.size)
        }
        if (out.size < expected) out = out.copyOf(expected)
        cacheIdx = idx
        cacheData = out
        return out
    }

    // Formato "RVZ packed": trechos de dados e trechos de lixo (junk), este último vira zeros.
    private fun unpack(raw: ByteArray, start: Int, total: Int): ByteArray {
        val out = ByteArray(total)
        var o = 0
        var p = start
        while (o < total && p + 4 <= raw.size) {
            val v = u32(raw, p)
            p += 4
            val junk = (v and 0x80000000L) != 0L
            val sz = (v and 0x7FFFFFFFL).toInt()
            val n = minOf(sz, total - o)
            if (junk) {
                p += 68
            } else {
                val avail = minOf(n, raw.size - p)
                if (avail > 0) System.arraycopy(raw, p, out, o, avail)
                p += sz
            }
            o += n
        }
        return out
    }

    fun readData(part: Partition, off: Long, len: Int): ByteArray {
        val out = ByteArray(len)
        val sectorsPerGroup = chunkSize / 0x8000L
        val groupBytes = (sectorsPerGroup * 0x7C00L).toInt()
        val base = part.pds[0].firstSector
        var done = 0
        while (done < len) {
            val l = off + done
            val absSector = base + l / 0x7C00L
            val pd = part.pds.firstOrNull {
                absSector >= it.firstSector && absSector < it.firstSector + it.nSectors
            } ?: throw IOException("setor $absSector fora da partição")
            val rel = absSector - pd.firstSector
            val gi = pd.groupIndex + rel / sectorsPerGroup
            val inGroup = ((rel % sectorsPerGroup) * 0x7C00L + (l % 0x7C00L)).toInt()
            val data = groupData(gi, groupBytes)
            val n = minOf(len - done, groupBytes - inGroup)
            System.arraycopy(data, inGroup, out, done, n)
            done += n
        }
        return out
    }
}

// ---------------------------------------------------------------------------
// Extração: main.dol, boot.bin, bi2.bin, apploader.img, fst.bin, filelist.txt
// ---------------------------------------------------------------------------

object Extractor {

    fun run(rvz: RvzReader, zip: ZipOutputStream, log: (String) -> Unit) {
        log("Compressão: ${rvz.compression} | chunk: ${rvz.chunkSize / 1024} KiB")
        log("Partições encontradas: ${rvz.partitions.size}")

        val discId = String(rvz.discHead, 0, 6, Charsets.ISO_8859_1)
        log("ID do disco: $discId")

        var part: RvzReader.Partition? = null
        for ((i, p) in rvz.partitions.withIndex()) {
            val id = String(rvz.readData(p, 0, 6), Charsets.ISO_8859_1)
            log("Partição $i: início dos dados = $id")
            if (id == discId && part == null) part = p
        }
        if (part == null) throw IOException("não achei a partição do jogo (ID $discId)")

        val boot = rvz.readData(part, 0, 0x440)
        val dolOff = u32(boot, 0x420) shl 2
        val fstOff = u32(boot, 0x424) shl 2
        val fstSize = u32(boot, 0x428) shl 2
        log("main.dol em 0x${dolOff.toString(16)} | FST em 0x${fstOff.toString(16)} (${fstSize} bytes)")
        put(zip, "boot.bin", boot)

        put(zip, "bi2.bin", rvz.readData(part, 0x440, 0x2000))

        val apHead = rvz.readData(part, 0x2440, 0x20)
        val apSize = 0x20 + u32(apHead, 0x14) + u32(apHead, 0x18)
        if (apSize in 0x20..0x1000000) {
            put(zip, "apploader.img", rvz.readData(part, 0x2440, apSize.toInt()))
            log("apploader.img: $apSize bytes")
        } else {
            log("apploader com tamanho estranho ($apSize), pulei")
        }

        val dolHead = rvz.readData(part, dolOff, 0x100)
        var end = 0x100L
        for (i in 0 until 18) {
            val o = u32(dolHead, i * 4)
            val s = u32(dolHead, 0x90 + i * 4)
            if (s > 0 && o + s > end) end = o + s
        }
        if (end > 0x2000000L) throw IOException("tamanho do main.dol estranho: $end")
        val dol = rvz.readData(part, dolOff, end.toInt())
        put(zip, "main.dol", dol)
        log("main.dol: $end bytes")

        if (fstSize in 12..0x4000000L) {
            val fst = rvz.readData(part, fstOff, fstSize.toInt())
            put(zip, "fst.bin", fst)
            put(zip, "filelist.txt", listFiles(fst).toByteArray(Charsets.UTF_8))
            log("fst.bin e filelist.txt salvos")
        } else {
            log("FST com tamanho estranho ($fstSize), pulei")
        }
    }

    // Extrai arquivos específicos do disco (pelo nome, ignorando maiúsculas/minúsculas).
    fun runFiles(
        rvz: RvzReader,
        zip: ZipOutputStream,
        wanted: List<String>,
        log: (String) -> Unit
    ) {
        val discId = String(rvz.discHead, 0, 6, Charsets.ISO_8859_1)
        var part: RvzReader.Partition? = null
        for (p in rvz.partitions) {
            val id = String(rvz.readData(p, 0, 6), Charsets.ISO_8859_1)
            if (id == discId && part == null) part = p
        }
        if (part == null) throw IOException("não achei a partição do jogo (ID $discId)")

        val boot = rvz.readData(part, 0, 0x440)
        val fstOff = u32(boot, 0x424) shl 2
        val fstSize = u32(boot, 0x428) shl 2
        if (fstSize !in 12..0x4000000L) throw IOException("FST com tamanho estranho: $fstSize")
        val fst = rvz.readData(part, fstOff, fstSize.toInt())

        val found = HashMap<String, LongArray>()
        collect(fst, found)
        log("Arquivos no disco: ${found.size}")

        for (w in wanted) {
            val e = found[w.lowercase()]
            if (e == null) {
                log("NÃO ACHEI: $w")
                continue
            }
            val off = e[0]
            val len = e[1]
            log("$w: $len bytes (offset 0x${off.toString(16)})")
            zip.putNextEntry(ZipEntry(w))
            var done = 0L
            while (done < len) {
                val n = minOf(1L shl 20, len - done).toInt()
                zip.write(rvz.readData(part, off + done, n))
                done += n
            }
            zip.closeEntry()
            log("$w salvo")
        }
    }

    private fun fstName(fst: ByteArray, names: Int, i: Int): String {
        val e = i * 12
        val off = ((fst[e + 1].toInt() and 0xFF) shl 16) or
            ((fst[e + 2].toInt() and 0xFF) shl 8) or (fst[e + 3].toInt() and 0xFF)
        var p = names + off
        val s = p
        while (p < fst.size && fst[p].toInt() != 0) p++
        return String(fst, s, p - s, Charsets.UTF_8)
    }

    private fun collect(fst: ByteArray, out: HashMap<String, LongArray>) {
        val total = u32(fst, 8).toInt()
        val names = total * 12

        fun walk(start: Int, end: Int, prefix: String) {
            var i = start
            while (i < end) {
                val e = i * 12
                val nm = fstName(fst, names, i)
                if (fst[e].toInt() == 1) {
                    val next = u32(fst, e + 8).toInt()
                    walk(i + 1, next, "$prefix$nm/")
                    i = next
                } else {
                    out[("$prefix$nm").lowercase()] = longArrayOf(u32(fst, e + 4) shl 2, u32(fst, e + 8))
                    i++
                }
            }
        }
        walk(1, total, "")
    }

    private fun put(zip: ZipOutputStream, name: String, data: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(data)
        zip.closeEntry()
    }

    private fun listFiles(fst: ByteArray): String {
        val total = u32(fst, 8).toInt()
        val names = total * 12
        val sb = StringBuilder()

        fun nameAt(i: Int): String {
            val e = i * 12
            val off = ((fst[e + 1].toInt() and 0xFF) shl 16) or
                ((fst[e + 2].toInt() and 0xFF) shl 8) or (fst[e + 3].toInt() and 0xFF)
            var p = names + off
            val s = p
            while (p < fst.size && fst[p].toInt() != 0) p++
            return String(fst, s, p - s, Charsets.UTF_8)
        }

        fun walk(start: Int, end: Int, prefix: String) {
            var i = start
            while (i < end) {
                val e = i * 12
                val isDir = fst[e].toInt() == 1
                val nm = nameAt(i)
                if (isDir) {
                    val next = u32(fst, e + 8).toInt()
                    sb.append(prefix).append(nm).append("/\n")
                    walk(i + 1, next, "$prefix$nm/")
                    i = next
                } else {
                    sb.append(prefix).append(nm).append("  ").append(u32(fst, e + 8)).append("\n")
                    i++
                }
            }
        }
        walk(1, total, "")
        return sb.toString()
    }
}

// ---------------------------------------------------------------------------
// Tela
// ---------------------------------------------------------------------------

private fun Activity.goImmersive() {
    @Suppress("DEPRECATION")
    window.decorView.systemUiVisibility = (
        View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        )
}

class MainActivity : Activity() {

    private val reqGame = 1001
    private val reqSave = 1002
    private val reqSaveElf = 1003
    private val prefs by lazy { getSharedPreferences("inazuma", MODE_PRIVATE) }

    private val gold = Color.parseColor("#FFB300")
    private val bg = Color.parseColor("#0B1220")

    private lateinit var gameStatus: TextView
    private lateinit var playButton: Button
    private lateinit var extractButton: Button
    private lateinit var elfButton: Button
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private var gameUri: Uri? = null
    private var gameName: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        goImmersive()

        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        // ---------- barra lateral ----------
        val side = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        side.addView(TextView(this).apply {
            text = "INAZUMA\nELEVEN"
            setTextColor(gold)
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
        })
        side.addView(TextView(this).apply {
            text = "GO STRIKERS 2013"
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(0, dp(4), 0, dp(16))
        })

        val pickButton = makeButton("ESCOLHER JOGO", "#1E88E5").apply {
            setOnClickListener { pickGame() }
        }
        side.addView(pickButton, LinearLayout.LayoutParams(-1, dp(46)))

        side.addView(TextView(this).apply {
            text = "FERRAMENTAS"
            setTextColor(Color.parseColor("#78909C"))
            textSize = 11f
            setPadding(0, dp(20), 0, dp(4))
        })
        extractButton = makeButton("EXTRAIR main.dol", "#43A047").apply {
            setOnClickListener { chooseSaveLocation(reqSave, "inazuma_sistema.zip") }
        }
        elfButton = makeButton("EXTRAIR .elf e .dlf", "#8E24AA").apply {
            setOnClickListener { chooseSaveLocation(reqSaveElf, "inazuma_elf.zip") }
        }
        val toolLp = { LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) } }
        side.addView(extractButton, toolLp())
        side.addView(elfButton, toolLp())

        val sideScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#070C16"))
            addView(side)
        }
        row.addView(sideScroll, LinearLayout.LayoutParams(dp(250), -1))

        // linha dourada
        row.addView(View(this).apply { setBackgroundColor(gold) }, LinearLayout.LayoutParams(dp(3), -1))

        // ---------- área principal ----------
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
        }
        content.addView(TextView(this).apply {
            text = "JOGO"
            setTextColor(Color.parseColor("#78909C"))
            textSize = 11f
        })
        gameStatus = TextView(this).apply {
            text = "Nenhum jogo selecionado"
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(4), 0, dp(12))
        }
        content.addView(gameStatus)

        logView = TextView(this).apply {
            setTextColor(Color.parseColor("#90CAF9"))
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        logScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#111A2E"))
            addView(logView)
        }
        content.addView(
            logScroll,
            LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(84) }
        )
        row.addView(content, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(row, FrameLayout.LayoutParams(-1, -1))

        // ---------- JOGAR grande no canto ----------
        playButton = makeButton("JOGAR", "#FFB300").apply {
            textSize = 22f
            setOnClickListener { startGame() }
        }
        root.addView(
            playButton,
            FrameLayout.LayoutParams(dp(220), dp(64), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, dp(28), dp(20))
            }
        )

        setContentView(root)
        setButtonsEnabled(false)
        setPlayEnabled(false)

        prefs.getString("game_uri", null)?.let { saved ->
            val uri = Uri.parse(saved)
            if (canRead(uri)) setGame(uri)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goImmersive()
    }

    private fun startGame() {
        val uri = gameUri ?: return
        startActivity(
            Intent(this, GameActivity::class.java)
                .putExtra("game_uri", uri.toString())
                .putExtra("game_name", gameName)
        )
    }

    private fun pickGame() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        startActivityForResult(intent, reqGame)
    }

    private fun chooseSaveLocation(code: Int, fileName: String) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        startActivityForResult(intent, code)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            reqGame -> {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
                prefs.edit().putString("game_uri", uri.toString()).apply()
                setGame(uri)
            }
            reqSave -> startExtraction(uri, false)
            reqSaveElf -> startExtraction(uri, true)
        }
    }

    private fun startExtraction(outUri: Uri, onlyElf: Boolean) {
        val game = gameUri ?: return
        setButtonsEnabled(false)
        logView.text = ""
        log("Iniciando extração...")

        Thread {
            try {
                contentResolver.openFileDescriptor(game, "r")!!.use { pfd ->
                    FileInputStream(pfd.fileDescriptor).use { fis ->
                        val rvz = RvzReader(fis.channel)
                        rvz.open()
                        ZipOutputStream(contentResolver.openOutputStream(outUri)!!).use { zip ->
                            if (onlyElf) {
                                Extractor.runFiles(
                                    rvz, zip, listOf("InazumaWii.elf", "InazumaWii.dlf")
                                ) { log(it) }
                            } else {
                                Extractor.run(rvz, zip) { log(it) }
                            }
                        }
                    }
                }
                log("PRONTO! Envie o zip que você salvou no chat.")
            } catch (e: Throwable) {
                log("ERRO: ${e.javaClass.simpleName}: ${e.message}")
            }
            runOnUiThread { setButtonsEnabled(true) }
        }.start()
    }

    private fun log(msg: String) {
        runOnUiThread {
            logView.append(msg + "\n")
            logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    private fun setButtonsEnabled(on: Boolean) {
        val enable = on && gameUri != null
        for (b in listOf(extractButton, elfButton)) {
            b.isEnabled = enable
            b.alpha = if (enable) 1f else 0.4f
        }
    }

    private fun setPlayEnabled(on: Boolean) {
        playButton.isEnabled = on
        playButton.alpha = if (on) 1f else 0.4f
    }

    private fun setGame(uri: Uri) {
        gameUri = uri
        gameName = displayName(uri)
        gameStatus.text = gameName
        setButtonsEnabled(true)
        setPlayEnabled(true)
    }

    private fun canRead(uri: Uri): Boolean = try {
        contentResolver.openInputStream(uri)?.use { true } ?: false
    } catch (_: Exception) {
        false
    }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) return c.getString(i)
        }
        return uri.lastPathSegment ?: "arquivo"
    }

    private fun makeButton(label: String, color: String) = Button(this).apply {
        text = label
        setTextColor(Color.parseColor("#0B1220"))
        typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply {
            setColor(Color.parseColor(color))
            cornerRadius = dp(10).toFloat()
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}

// ---------------------------------------------------------------------------
// Tela do jogo (por enquanto só mostra o status do motor nativo)
// ---------------------------------------------------------------------------

class StatusView(ctx: Context, private val lines: List<String>, private val onTap: () -> Unit) :
    View(ctx) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val d = resources.displayMetrics.density
        var y = height / 2f - (lines.size * 14 * d)
        for ((i, line) in lines.withIndex()) {
            paint.color = if (i == 0) Color.parseColor("#FFB300") else Color.WHITE
            paint.textSize = (if (i == 0) 24f else 15f) * d
            paint.isFakeBoldText = i == 0
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(line, width / 2f, y, paint)
            y += 30 * d
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) onTap()
        return true
    }
}

class GameActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        goImmersive()
        val name = intent.getStringExtra("game_name") ?: "jogo"
        setContentView(
            StatusView(
                this,
                listOf(
                    "MOTOR NATIVO AINDA NÃO CONECTADO",
                    "Jogo: $name",
                    "O código traduzido (13.742 funções) será ligado aqui.",
                    "Toque na tela para voltar"
                )
            ) { finish() }
        )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goImmersive()
    }
}
EOF_FILE
# FIM
