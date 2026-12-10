package io.github.adyan5786.phantompad.core.trust

interface IKeyStore {
    fun setCorruptionListener(listener: KeyStoreCorruptionListener?)

    fun getIdentityKeyPair(): IdentityKeyPair?

    fun saveIdentityKeyPair(identity: IdentityKeyPair)

    fun getOrCreateIdentityKeyPair(): IdentityKeyPair

    fun deleteIdentityKeyPair(): Boolean

    fun getPairedHosts(): List<PairedHostRecord>

    fun getPairedHost(hostId: String): PairedHostRecord?

    fun findPairedHostByPublicKey(publicKey: ByteArray): PairedHostRecord?

    fun savePairedHost(host: PairedHostRecord)

    fun revokeHost(hostId: String): Boolean

    fun forgetHost(hostId: String): Boolean
}
