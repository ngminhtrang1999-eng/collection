package com.collection.tracker.security

import com.collection.tracker.core.sync.PairingCodec
import com.collection.tracker.core.sync.PairingFormatException
import com.collection.tracker.core.sync.PairingInfo

/** Lưu nguyên mã ghép đôi (gồm khoá 32 byte) trong SecretStore mã hoá Keystore AES-GCM. */
class SyncPairingStore(private val secrets: SecretStore) {
    fun save(raw: String): PairingInfo {
        val pairing = PairingCodec.parse(raw)
        secrets.putSecret(KEY, raw.trim())
        return pairing
    }

    fun load(): PairingInfo? {
        val raw = secrets.getSecret(KEY) ?: return null
        return try {
            PairingCodec.parse(raw)
        } catch (_: PairingFormatException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    fun isPaired(): Boolean = load() != null

    fun clear() {
        secrets.removeSecret(KEY)
    }

    private companion object {
        const val KEY = "sync_pairing_code"
    }
}
