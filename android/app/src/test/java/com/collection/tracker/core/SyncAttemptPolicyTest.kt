package com.collection.tracker.core

import com.collection.tracker.core.sync.PairingInfo
import com.collection.tracker.core.sync.SyncAttemptPolicy
import com.collection.tracker.core.sync.SyncConnectOutcome
import com.collection.tracker.core.sync.SyncTcpConnector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class SyncAttemptPolicyTest {
    private fun message(failure: String? = null, unreachable: Boolean = false, manual: Boolean, previous: String? = null) =
        SyncAttemptPolicy.message(failure, unreachable, manual, previous)

    @Test
    fun manualSyncReportsUnreachablePc() {
        assertEquals(SyncAttemptPolicy.UNREACHABLE, message(unreachable = true, manual = true, previous = "cũ"))
    }

    @Test
    fun automaticSyncStaysQuietAndKeepsEarlierMessage() {
        assertNull(message(unreachable = true, manual = false))
        assertEquals("cũ", message(unreachable = true, manual = false, previous = "cũ"))
    }

    @Test
    fun failureIsReportedAndSuccessClearsIt() {
        for (manual in listOf(true, false)) {
            assertEquals("hỏng", message(failure = "hỏng", manual = manual, previous = "cũ"))
            assertNull(message(manual = manual, previous = "cũ"))
        }
    }

    @Test
    fun closedPortCountsAsUnreachable() {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val pairing = PairingInfo(hosts = listOf("127.0.0.1"), port = port, key = ByteArray(32))
        assertEquals(SyncConnectOutcome.Skipped, SyncTcpConnector.connect(pairing))
    }
}
