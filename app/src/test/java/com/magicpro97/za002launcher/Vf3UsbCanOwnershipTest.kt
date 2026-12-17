package com.magicpro97.za002launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class Vf3UsbCanOwnershipTest {
    @Test
    fun selectionOpenConfigurationAndReadFailuresAllCloseTheConnectionOnce() {
        for (fault in listOf("select", "open", "configure", "read", null)) {
            var connectionCloses = 0
            var portCloses = 0
            var portOpen = false
            fun closePort() {
                if (portOpen) {
                    portOpen = false
                    portCloses++
                    connectionCloses++
                }
            }
            fun failAt(phase: String) {
                if (fault == phase) throw IOException(phase)
            }
            val run = {
                useVf3UsbPort(
                    acquirePort = { failAt("select"); Unit },
                    openPort = {
                        portOpen = true
                        try {
                            failAt("open")
                        } catch (failure: IOException) {
                            closePort()
                            throw failure
                        }
                    },
                    closePort = { closePort() },
                    closeConnection = { connectionCloses++ },
                ) {
                    failAt("configure")
                    failAt("read")
                }
            }
            if (fault == null) run() else assertThrows(IOException::class.java, run)
            assertEquals("$fault connection releases", 1, connectionCloses)
            assertEquals("$fault port releases", if (fault == "select") 0 else 1, portCloses)
        }
    }
}
