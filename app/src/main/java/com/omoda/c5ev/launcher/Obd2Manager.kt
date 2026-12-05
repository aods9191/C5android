package com.omoda.c5ev.launcher

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

data class EvVehicleData(
    val speedKmh: Int = 0,
    val socPercent: Float = 0f,
    val hvVoltage: Float = 0f,
    val batteryTemp: Int = 0,
    val aux12vVoltage: Float = 0f,
    val isConnected: Boolean = false
)

class Obd2Manager(private val onDataUpdated: (EvVehicleData) -> Unit) {

    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var socket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    private var pollingJob: Job? = null

    @SuppressLint("MissingPermission")
    fun connectAndStart(bluetoothAdapter: BluetoothAdapter?) {
        pollingJob?.cancel()
        pollingJob = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) {
                try {
                    if (socket == null || socket?.isConnected != true) {
                        val device: BluetoothDevice? = bluetoothAdapter?.bondedDevices?.find {
                            val devName = it.name ?: ""
                            devName.contains("Vlink", ignoreCase = true) ||
                                devName.contains("OBD", ignoreCase = true) ||
                                devName.contains("iCar", ignoreCase = true)
                        }

                        if (device != null) {
                            socket = device.createRfcommSocketToServiceRecord(sppUuid)
                            socket?.connect()
                            inputStream = socket?.inputStream
                            outputStream = socket?.outputStream
                            initElm327()
                        } else {
                            delay(5000L)
                            continue
                        }
                    }

                    val auxVolt = parseVoltage(sendCommand("ATRV"))
                    val speed = parseSpeed(sendCommand("010D"))

                    sendCommand("ATSH 7E4")
                    val socRaw = sendCommand("220101")
                    val soc = parseOmodaSoc(socRaw)
                    val hvVolt = parseOmodaHvVoltage(socRaw)
                    val batTemp = parseOmodaBatTemp(socRaw)
                    sendCommand("ATSH 7DF")

                    withContext(Dispatchers.Main) {
                        onDataUpdated(
                            EvVehicleData(
                                speedKmh = speed,
                                socPercent = soc,
                                hvVoltage = hvVolt,
                                batteryTemp = batTemp,
                                aux12vVoltage = auxVolt,
                                isConnected = true
                            )
                        )
                    }
                    delay(500L)
                } catch (_: Exception) {
                    closeConnection()
                    withContext(Dispatchers.Main) {
                        onDataUpdated(EvVehicleData(isConnected = false))
                    }
                    delay(3000L)
                }
            }
        }
    }

    private fun initElm327() {
        sendCommand("ATZ")
        Thread.sleep(500L)
        sendCommand("ATE0")
        sendCommand("ATL0")
        sendCommand("ATS0")
        sendCommand("ATSP6")
    }

    private fun sendCommand(cmd: String): String {
        val out = outputStream ?: return ""
        val inp = inputStream ?: return ""
        out.write((cmd + "\r").toByteArray())
        out.flush()

        val sb = StringBuilder()
        val startTime = System.currentTimeMillis()
        while (System.currentTimeMillis() - startTime < 1500L) {
            if (inp.available() > 0) {
                val c = inp.read()
                if (c == -1 || c.toChar() == '>') break
                sb.append(c.toChar())
            }
        }
        return sb.toString().replace("\r", "").replace("\n", "").trim()
    }

    private fun parseVoltage(raw: String): Float {
        return raw.replace("V", "", ignoreCase = true).toFloatOrNull() ?: 0f
    }

    private fun parseSpeed(raw: String): Int {
        val idx = raw.indexOf("410D")
        if (idx != -1 && raw.length >= idx + 6) {
            return raw.substring(idx + 4, idx + 6).toIntOrNull(16) ?: 0
        }
        return 0
    }

    private fun parseOmodaSoc(raw: String): Float {
        val idx = raw.indexOf("620101")
        if (idx != -1 && raw.length >= idx + 10) {
            val hex = raw.substring(idx + 6, idx + 10)
            val rawVal = hex.toIntOrNull(16) ?: 0
            return (rawVal * 0.1f).coerceIn(0f, 100f)
        }
        return 0f
    }

    private fun parseOmodaHvVoltage(raw: String): Float {
        val idx = raw.indexOf("620101")
        if (idx != -1 && raw.length >= idx + 14) {
            val hex = raw.substring(idx + 10, idx + 14)
            return (hex.toIntOrNull(16) ?: 0) * 0.1f
        }
        return 0f
    }

    private fun parseOmodaBatTemp(raw: String): Int {
        val idx = raw.indexOf("620101")
        if (idx != -1 && raw.length >= idx + 16) {
            val hex = raw.substring(idx + 14, idx + 16)
            return (hex.toIntOrNull(16) ?: 40) - 40
        }
        return 0
    }

    fun closeConnection() {
        try {
            inputStream?.close()
            outputStream?.close()
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
    }

    fun stop() {
        pollingJob?.cancel()
        closeConnection()
    }
}
