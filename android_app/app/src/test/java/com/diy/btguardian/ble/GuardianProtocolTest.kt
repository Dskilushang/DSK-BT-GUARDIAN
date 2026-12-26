package com.diy.btguardian.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests unitaires du protocole BLE (UUID, trames de commande, parsing du statut).
 * Aucun matériel requis : ils tournent sur la JVM via `./gradlew testDebugUnitTest`.
 */
class GuardianProtocolTest {

    @Test
    fun `les commandes volume sont bornées entre 0 et 50`() {
        assertArrayEquals(byteArrayOf(0x01, 0x00), GuardianProtocol.volumeCommand(-5))
        assertArrayEquals(byteArrayOf(0x01, 0x0A), GuardianProtocol.volumeCommand(10))
        assertArrayEquals(byteArrayOf(0x01, 0x32), GuardianProtocol.volumeCommand(99))
    }

    @Test
    fun `les commandes booleennes encodent 0 ou 1`() {
        assertArrayEquals(byteArrayOf(0x02, 0x01), GuardianProtocol.lockCommand(true))
        assertArrayEquals(byteArrayOf(0x02, 0x00), GuardianProtocol.lockCommand(false))
        assertArrayEquals(byteArrayOf(0x03, 0x01), GuardianProtocol.powerCommand(true))
        assertArrayEquals(byteArrayOf(0x03, 0x00), GuardianProtocol.powerCommand(false))
    }

    @Test
    fun `les commandes de service ont le bon opcode`() {
        assertArrayEquals(byteArrayOf(0x04), GuardianProtocol.statusCommand())
        assertArrayEquals(byteArrayOf(0x05), GuardianProtocol.rescanCommand())
    }

    @Test
    fun `le PIN est encodé en ASCII sur 6 octets`() {
        assertArrayEquals(
            byteArrayOf(0x31, 0x32, 0x33, 0x34, 0x35, 0x36),
            GuardianProtocol.pinCommand("123456")
        )
    }

    @Test
    fun `le statut complet est décodé`() {
        val status = GuardianProtocol.parseStatus(
            "AUTH:1;VOL:10;LOCK:1;PWR:0;RSSI:-75;SPK:EnceinteSalon"
        )
        assertTrue(status.authenticated)
        assertEquals(10, status.volume)
        assertEquals(true, status.lock)
        assertEquals(false, status.power)
        assertEquals(-75, status.rssi)
        assertEquals("EnceinteSalon", status.speaker)
    }

    @Test
    fun `un statut partiel ne fait pas planter le décodage`() {
        val status = GuardianProtocol.parseStatus("AUTH:0")
        assertFalse(status.authenticated)
        assertNull(status.volume)
        assertNull(status.lock)
        assertNull(status.power)
        assertNull(status.rssi)
        assertNull(status.speaker)
    }

    @Test
    fun `les notifications d authentification sont reconnues`() {
        assertTrue(GuardianProtocol.STATUS_AUTH_OK.contains("AUTH_OK"))
        assertTrue(GuardianProtocol.STATUS_AUTH_KO.contains("AUTH_KO"))
    }
}
