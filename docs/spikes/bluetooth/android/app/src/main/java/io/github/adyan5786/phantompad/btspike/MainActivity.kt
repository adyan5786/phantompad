package io.github.adyan5786.phantompad.btspike

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import kotlin.concurrent.thread
import kotlin.math.ceil

class MainActivity : Activity() {
    companion object {
        private const val TAG = "BtSpike"
        private const val FRAME_SIZE = 40
        private const val DEFAULT_UUID = "7f3c9a10-4b2d-4c8e-9f1a-5068616e746f"
        private const val PERIOD_NS = 8_000_000L // 125 Hz
    }

    private lateinit var logView: TextView
    private val logBuilder = StringBuilder()
    private val running = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        logView = TextView(this).apply {
            textSize = 13f
            setPadding(24, 24, 24, 24)
        }
        setContentView(ScrollView(this).apply { addView(logView) })
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 100)
            appendLog("Waiting for BLUETOOTH_CONNECT permission...")
            return
        }
        val mode = intent?.getStringExtra("mode") ?: return
        if (!running.compareAndSet(false, true)) {
            appendLog("Run already in progress; ignoring $mode")
            return
        }
        val devicePrefix = intent.getStringExtra("device") ?: "DESKTOP"
        val uuidStr = intent.getStringExtra("uuid") ?: DEFAULT_UUID
        val durationSec = intent.getIntExtra("durationSec", 300)
        val trials = intent.getIntExtra("trials", 10)
        val insecure = intent.getBooleanExtra("insecure", false)
        val wifiLoad = intent.getBooleanExtra("wifiLoad", false)
        val wifiPort = intent.getIntExtra("wifiPort", 19876)

        thread(name = "BtSpikeWorker") {
            try {
                runSpike(mode, devicePrefix, UUID.fromString(uuidStr), durationSec, trials, insecure, wifiLoad, wifiPort)
            } catch (t: Throwable) {
                appendLog("ERROR: ${t.javaClass.simpleName}: ${t.message}")
                Log.e(TAG, "Spike error", t)
            } finally {
                running.set(false)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            handleIntent(intent)
        } else {
            appendLog("BLUETOOTH_CONNECT denied")
        }
    }

    @SuppressLint("MissingPermission")
    private fun findDevice(prefixOrMac: String): BluetoothDevice? {
        val mgr = getSystemService(BluetoothManager::class.java)
        val adapter: BluetoothAdapter = mgr?.adapter ?: return null
        val bonded = adapter.bondedDevices?.firstOrNull {
            (it.name ?: "").contains(prefixOrMac, ignoreCase = true) || it.address.equals(prefixOrMac, ignoreCase = true)
        }
        if (bonded != null) return bonded
        val upper = prefixOrMac.uppercase(Locale.US)
        if (BluetoothAdapter.checkBluetoothAddress(upper)) {
            return adapter.getRemoteDevice(upper)
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private fun openSocket(device: BluetoothDevice, uuid: UUID, insecure: Boolean): BluetoothSocket {
        val sock = if (insecure) {
            device.createInsecureRfcommSocketToServiceRecord(uuid)
        } else {
            device.createRfcommSocketToServiceRecord(uuid)
        }
        sock.connect()
        return sock
    }

    private fun runSpike(
        mode: String,
        devicePrefix: String,
        uuid: UUID,
        durationSec: Int,
        trials: Int,
        insecure: Boolean,
        wifiLoad: Boolean,
        wifiPort: Int
    ) {
        appendLog("Starting mode=$mode device=$devicePrefix uuid=$uuid duration=${durationSec}s insecure=$insecure wifiLoad=$wifiLoad")
        val device = findDevice(devicePrefix)
            ?: throw IllegalStateException("No bonded device or valid MAC matching '$devicePrefix'")
        appendLog("Target device: ${device.name} (${device.address}) bondState=${device.bondState}")

        val stopWifi = AtomicBoolean(false)
        var wifiServer: ServerSocket? = null
        if (wifiLoad) {
            wifiServer = ServerSocket(wifiPort)
            thread(name = "WifiHotspotLoad", isDaemon = true) {
                val buf = ByteArray(65536)
                while (!stopWifi.get()) {
                    try {
                        val client = wifiServer.accept()
                        client.tcpNoDelay = true
                        thread(isDaemon = true) {
                            runCatching {
                                client.use { c ->
                                    val inp = c.getInputStream()
                                    val out = c.getOutputStream()
                                    while (!stopWifi.get()) {
                                        val n = inp.read(buf)
                                        if (n <= 0) break
                                        out.write(buf, 0, n)
                                    }
                                }
                            }.onFailure { Log.w(TAG, "WifiHotspotLoad client err: ${it.message}") }
                        }
                    } catch (_: Throwable) {
                        if (stopWifi.get()) break
                    }
                }
            }
            appendLog("Wi-Fi hotspot TCP echo server listening on port $wifiPort")
        }

        try {
            when (mode) {
                "stream" -> runStream(device, uuid, durationSec, insecure)
                "reconnect" -> runReconnect(device, uuid, trials, insecure)
                "insecure_probe" -> runProbe(device, uuid, insecure = true)
                "secure_probe" -> runProbe(device, uuid, insecure = false)
                else -> appendLog("Unknown mode: $mode")
            }
        } finally {
            stopWifi.set(true)
            runCatching { wifiServer?.close() }
        }
    }

    private fun runStream(device: BluetoothDevice, uuid: UUID, durationSec: Int, insecure: Boolean) {
        val tConn0 = System.nanoTime()
        val socket = openSocket(device, uuid, insecure)
        val connectMs = (System.nanoTime() - tConn0) / 1e6
        appendLog(String.format(Locale.US, "Connected in %.2f ms (insecure=%s)", connectMs, insecure))

        val rttSamplesMs = DoubleArray(durationSec * 130 + 256)
        val gapSamplesMs = DoubleArray(durationSec * 130 + 256)
        var rttCount = 0
        var gapCount = 0
        var maxRttMs = 0.0
        var maxGapMs = 0.0
        var rxFrames = 0L
        var txFrames = 0L
        var readErr: String? = null
        val done = AtomicBoolean(false)

        socket.use { sock ->
            val inp: InputStream = sock.inputStream
            val out: OutputStream = sock.outputStream

            val reader = thread(name = "BtReader") {
                val readChunk = ByteArray(4096)
                val rxBuf = ByteArray(FRAME_SIZE)
                val bb = ByteBuffer.wrap(rxBuf).order(ByteOrder.LITTLE_ENDIAN)
                var filled = 0
                var prevRxNs = 0L
                try {
                    while (!done.get()) {
                        val n = inp.read(readChunk)
                        if (n <= 0) {
                            return@thread
                        }
                        val nowNs = System.nanoTime()
                        var off = 0
                        while (off < n) {
                            val take = minOf(FRAME_SIZE - filled, n - off)
                            System.arraycopy(readChunk, off, rxBuf, filled, take)
                            filled += take
                            off += take
                            if (filled == FRAME_SIZE) {
                                filled = 0
                                val rxSeq = bb.getLong(0)
                                val echoedSeq = bb.getLong(16)
                                val echoedTxNs = bb.getLong(24)
                                val rttMs = if (echoedSeq >= 0) (nowNs - echoedTxNs) / 1e6 else -1.0
                                if (rttMs >= 0) {
                                    if (rttCount < rttSamplesMs.size) {
                                        rttSamplesMs[rttCount++] = rttMs
                                    }
                                    if (rttMs > maxRttMs) maxRttMs = rttMs
                                }

                                if (prevRxNs != 0L) {
                                    val gapMs = (nowNs - prevRxNs) / 1e6
                                    if (gapCount < gapSamplesMs.size) {
                                        gapSamplesMs[gapCount++] = gapMs
                                    }
                                    if (gapMs > maxGapMs) maxGapMs = gapMs
                                }
                                prevRxNs = nowNs
                                if (rxFrames < 10 || rxFrames % 125 == 0L) {
                                    Log.i(TAG, String.format(Locale.US, "sample rxSeq=%d echoSeq=%d rtt=%.2f ms", rxSeq, echoedSeq, rttMs))
                                }
                                rxFrames++
                            }
                        }
                    }
                } catch (t: Throwable) {
                    if (!done.get()) {
                        readErr = "${t.javaClass.simpleName}: ${t.message}"
                    }
                }
            }

            val txBuf = ByteArray(FRAME_SIZE)
            val txBb = ByteBuffer.wrap(txBuf).order(ByteOrder.LITTLE_ENDIAN)
            val totalFrames = durationSec * 125L
            val startNs = System.nanoTime()
            var nextTickNs = startNs
            var lastLogNs = startNs

            for (seq in 0 until totalFrames) {
                val nowNs = System.nanoTime()
                val waitNs = nextTickNs - nowNs
                if (waitNs > 1_500_000L) {
                    LockSupport.parkNanos(waitNs - 500_000L)
                }
                while (System.nanoTime() < nextTickNs) {
                    // short sub-ms spin for accurate 125 Hz pacing
                }
                val sendNs = System.nanoTime()
                txBb.putLong(0, seq)
                txBb.putLong(8, sendNs)
                txBb.putLong(16, -1L)
                txBb.putLong(24, 0L)
                txBb.putLong(32, 0L)
                out.write(txBuf)
                txFrames++
                nextTickNs += PERIOD_NS

                if (sendNs - lastLogNs >= 1_000_000_000L) {
                    val elapsedS = (sendNs - startNs) / 1e9
                    Log.i(TAG, String.format(Locale.US, "[phone %.1fs] tx=%d rx=%d maxRtt=%.2f ms maxGap=%.2f ms", elapsedS, txFrames, rxFrames, maxRttMs, maxGapMs))
                    lastLogNs = sendNs
                }
            }

            // Allow last in-flight echoes to return briefly
            Thread.sleep(200)
            done.set(true)
            runCatching { sock.close() }
            reader.join(2000)
        }

        val rttSorted = rttSamplesMs.copyOf(rttCount).apply { sort() }
        val gapSorted = gapSamplesMs.copyOf(gapCount).apply { sort() }
        val summary = buildString {
            appendLine("=== STREAM RESULT ===")
            appendLine(String.format(Locale.US, "connectMs=%.2f insecure=%s", connectMs, insecure))
            appendLine("txFrames=$txFrames rxFrames=$rxFrames loss=${txFrames - rxFrames} readErr=$readErr")
            appendLine(String.format(
                Locale.US,
                "rttMs: p50=%.2f p95=%.2f p99=%.2f max=%.2f (oneWayEst p50=%.2f p99=%.2f)",
                percentile(rttSorted, 0.50),
                percentile(rttSorted, 0.95),
                percentile(rttSorted, 0.99),
                maxRttMs,
                percentile(rttSorted, 0.50) / 2.0,
                percentile(rttSorted, 0.99) / 2.0
            ))
            appendLine(String.format(
                Locale.US,
                "rxGapMs: p50=%.2f p95=%.2f p99=%.2f longestStall=%.2f",
                percentile(gapSorted, 0.50),
                percentile(gapSorted, 0.95),
                percentile(gapSorted, 0.99),
                maxGapMs
            ))
        }
        saveResult(summary)
        appendLog(summary)
    }

    private fun runReconnect(device: BluetoothDevice, uuid: UUID, trials: Int, insecure: Boolean) {
        val closeToConnect = DoubleArray(trials)
        val connectOnly = DoubleArray(trials)
        val closeToFirstEcho = DoubleArray(trials)
        val txBuf = ByteArray(FRAME_SIZE)
        val txBb = ByteBuffer.wrap(txBuf).order(ByteOrder.LITTLE_ENDIAN)
        val rxBuf = ByteArray(FRAME_SIZE)

        var sock = openSocket(device, uuid, insecure)
        sendBurst(sock, txBuf, txBb, rxBuf, 25)

        for (i in 0 until trials) {
            val tClose = System.nanoTime()
            runCatching { sock.close() }
            val tConnStart = System.nanoTime()
            sock = openSocket(device, uuid, insecure)
            val tConnEnd = System.nanoTime()

            txBb.putLong(0, i.toLong())
            txBb.putLong(8, System.nanoTime())
            sock.outputStream.write(txBuf)
            var filled = 0
            while (filled < FRAME_SIZE) {
                val n = sock.inputStream.read(rxBuf, filled, FRAME_SIZE - filled)
                if (n <= 0) throw IllegalStateException("EOF during reconnect echo")
                filled += n
            }
            val tEcho = System.nanoTime()

            closeToConnect[i] = (tConnEnd - tClose) / 1e6
            connectOnly[i] = (tConnEnd - tConnStart) / 1e6
            closeToFirstEcho[i] = (tEcho - tClose) / 1e6
            appendLog(String.format(
                Locale.US,
                "Reconnect #%d: connectOnly=%.1f ms closeToConnect=%.1f ms closeToFirstEcho=%.1f ms",
                i + 1, connectOnly[i], closeToConnect[i], closeToFirstEcho[i]
            ))
            sendBurst(sock, txBuf, txBb, rxBuf, 25)
        }
        runCatching { sock.close() }

        closeToConnect.sort()
        connectOnly.sort()
        closeToFirstEcho.sort()
        val summary = buildString {
            appendLine("=== RECONNECT RESULT (n=$trials) ===")
            appendLine(String.format(
                Locale.US,
                "connectOnlyMs: min=%.1f p50=%.1f p99=%.1f max=%.1f",
                connectOnly.first(), percentile(connectOnly, 0.50), percentile(connectOnly, 0.99), connectOnly.last()
            ))
            appendLine(String.format(
                Locale.US,
                "closeToConnectMs: min=%.1f p50=%.1f p99=%.1f max=%.1f",
                closeToConnect.first(), percentile(closeToConnect, 0.50), percentile(closeToConnect, 0.99), closeToConnect.last()
            ))
            appendLine(String.format(
                Locale.US,
                "closeToFirstEchoMs: min=%.1f p50=%.1f p99=%.1f max=%.1f",
                closeToFirstEcho.first(), percentile(closeToFirstEcho, 0.50), percentile(closeToFirstEcho, 0.99), closeToFirstEcho.last()
            ))
        }
        saveResult(summary)
        appendLog(summary)
    }

    private fun sendBurst(sock: BluetoothSocket, txBuf: ByteArray, txBb: ByteBuffer, rxBuf: ByteArray, count: Int) {
        for (j in 0 until count) {
            txBb.putLong(0, j.toLong())
            txBb.putLong(8, System.nanoTime())
            sock.outputStream.write(txBuf)
            var filled = 0
            while (filled < FRAME_SIZE) {
                val n = sock.inputStream.read(rxBuf, filled, FRAME_SIZE - filled)
                if (n <= 0) break
                filled += n
            }
            Thread.sleep(8)
        }
    }

    private fun runProbe(device: BluetoothDevice, uuid: UUID, insecure: Boolean) {
        val t0 = System.nanoTime()
        val label = if (insecure) "INSECURE PROBE" else "SECURE PROBE"
        try {
            openSocket(device, uuid, insecure = insecure).use { sock ->
                val ms = (System.nanoTime() - t0) / 1e6
                val txBuf = ByteArray(FRAME_SIZE)
                val rxBuf = ByteArray(FRAME_SIZE)
                sock.outputStream.write(txBuf)
                var filled = 0
                while (filled < FRAME_SIZE) {
                    val n = sock.inputStream.read(rxBuf, filled, FRAME_SIZE - filled)
                    if (n <= 0) throw IllegalStateException("EOF")
                    filled += n
                }
                val msg = String.format(Locale.US, "=== %s ===\nCONNECTED & ECHOED in %.1f ms (bondState=%d)", label, ms, device.bondState)
                saveResult(msg)
                appendLog(msg)
            }
        } catch (t: Throwable) {
            val ms = (System.nanoTime() - t0) / 1e6
            val msg = String.format(Locale.US, "=== %s ===\nREJECTED/FAILED after %.1f ms (bondState=%d): %s: %s", label, ms, device.bondState, t.javaClass.simpleName, t.message)
            saveResult(msg)
            appendLog(msg)
        }
    }

    private fun percentile(sorted: DoubleArray, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val idx = ceil(p * sorted.size).toInt().minus(1).coerceIn(0, sorted.size - 1)
        return sorted[idx]
    }

    private fun saveResult(text: String) {
        File(filesDir, "last_result.txt").writeText(text)
    }

    private fun appendLog(msg: String) {
        Log.i(TAG, msg)
        runOnUiThread {
            logBuilder.append(msg).append('\n')
            logView.text = logBuilder.toString()
        }
    }
}
