package com.collection.tracker.core

import com.collection.tracker.core.sync.PairingCodec
import com.collection.tracker.core.sync.PairingFormatException
import com.collection.tracker.core.sync.SyncCrypto
import com.collection.tracker.core.sync.SyncItemSanitizer
import com.collection.tracker.core.sync.SyncProtocolException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class SyncProtocolTest {
    private fun hex(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun nodeAndKotlinShareTheSameFixedEncryptedFrame() {
        val path = System.getProperty("sync.protocol.vector")
            ?: "../../shared-tests/sync-protocol-vector.json"
        val root = Json.parseToJsonElement(File(path).readText()).jsonObject
        val key = hex(root.getValue("key_hex").jsonPrimitive.content)
        val nonce = hex(root.getValue("nonce_hex").jsonPrimitive.content)
        val challenge = root.getValue("challenge_hex").jsonPrimitive.content
        val direction = root.getValue("direction").jsonPrimitive.content
        val seq = root.getValue("seq").jsonPrimitive.int
        val payload = root.getValue("payload").jsonObject
        val frame = SyncCrypto.encrypt(key, nonce, challenge, direction, seq, payload)
        assertEquals(root.getValue("frame_hex").jsonPrimitive.content, SyncCrypto.bytesToHex(frame))

        val decoded = SyncCrypto.decrypt(key, frame)
        assertEquals(seq, decoded.getValue("seq").jsonPrimitive.int)
        assertEquals("hello", decoded.getValue("type").jsonPrimitive.content)
        assertEquals(1, decoded.getValue("protocol").jsonPrimitive.int)
        assertEquals(1_800_000_000_000L, decoded.getValue("pc_now").jsonPrimitive.long)
        SyncCrypto.validateEnvelope(decoded, challenge, direction, seq)

        val tampered = frame.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 1).toByte()
        val badTag = assertThrows(SyncProtocolException::class.java) { SyncCrypto.decrypt(key, tampered) }
        assertEquals("auth_failed", badTag.code)

        val wrongKey = ByteArray(32) { 0x11 }
        val badKey = assertThrows(SyncProtocolException::class.java) { SyncCrypto.decrypt(wrongKey, frame) }
        assertEquals("auth_failed", badKey.code)

        assertEquals(
            "bad_sequence",
            assertThrows(SyncProtocolException::class.java) {
                SyncCrypto.validateEnvelope(decoded, challenge, direction, seq + 1)
            }.code
        )
        assertEquals(
            "bad_challenge",
            assertThrows(SyncProtocolException::class.java) {
                SyncCrypto.validateEnvelope(decoded, challenge, direction, seq)
                SyncCrypto.validateEnvelope(decoded, "00".repeat(16), direction, seq)
            }.code
        )
        assertEquals(
            "bad_direction",
            assertThrows(SyncProtocolException::class.java) {
                SyncCrypto.validateEnvelope(decoded, challenge, "phone", seq)
            }.code
        )
    }

    @Test
    fun pairingAcceptsOnlyValidIpv4PortAnd32ByteKey() {
        val key = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 7 })
        val valid = """{"v":1,"hosts":["192.168.1.5","10.0.0.8"],"port":47811,"key":"$key"}"""
        val pairing = PairingCodec.parse(valid)
        assertEquals(listOf("192.168.1.5", "10.0.0.8"), pairing.hosts)
        assertEquals(47811, pairing.port)
        assertArrayEquals(ByteArray(32) { 7 }, pairing.key)

        assertThrows(PairingFormatException::class.java) {
            PairingCodec.parse("""{"v":2,"hosts":["192.168.1.5"],"port":47811,"key":"$key"}""")
        }
        assertThrows(PairingFormatException::class.java) {
            PairingCodec.parse("""{"v":1,"hosts":["không-phải-ip"],"port":47811,"key":"$key"}""")
        }
        assertThrows(PairingFormatException::class.java) {
            PairingCodec.parse("""{"v":1,"hosts":["192.168.1.5"],"port":70000,"key":"$key"}""")
        }
        val shortKey = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(31) { 7 })
        assertThrows(PairingFormatException::class.java) {
            PairingCodec.parse("""{"v":1,"hosts":["192.168.1.5"],"port":47811,"key":"$shortKey"}""")
        }
    }

    @Test
    fun receivedSyncItemsAreSanitizedLikeImportedFile() {
        val text = """
            [
              {"sync_id":"11111111-1111-4111-8111-111111111111","type":"comic","title":"  Truyện Việt  ","status":"plan","current":12.5,"latest":20,"source_url":"https://site.test/x","read_url":"file:///secret","cover_url":"https://ignored.test/cover.jpg","deleted_at":null,"meta_at":2000,"progress_rev":3,"unknown":"bị bỏ"},
              {"sync_id":"not-a-uuid","type":"comic","title":"Hỏng id"},
              {"sync_id":"22222222-2222-4222-8222-222222222222","type":"game","title":"Loại lạ"},
              {"sync_id":"33333333-3333-4333-8333-333333333333","type":"ln","title":"Số sai","current":"12","latest":-5,"status":"sleeping","read_url":"javascript:alert(1)","cover_url":null,"deleted_at":-1}
            ]
        """.trimIndent()
        val parsed = SyncItemSanitizer.parseArray(Json.parseToJsonElement(text))
        assertEquals(2, parsed.invalid)
        assertEquals(2, parsed.items.size)
        val good = parsed.items[0]
        assertEquals("Truyện Việt", good.title)
        assertEquals("https://site.test/x", good.sourceUrl)
        assertNull(good.readUrl)
        assertEquals(12.5, good.current, 0.0)
        assertEquals(3, good.progressRev)
        assertEquals(2000L, good.metaAt)
        val loose = parsed.items[1]
        assertEquals("watching", loose.status)
        assertEquals(0.0, loose.current, 0.0)
        assertEquals(0.0, loose.latest, 0.0)
        assertNull(loose.readUrl)
        assertNull(loose.deletedAt)
        assertTrue(loose.createdAt > 0)
    }
}
