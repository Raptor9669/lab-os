package com.labos.platform.internal.secrets

import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.PredefinedAeadParameters
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.TenantSecrets
import com.labos.platform.atUtc
import com.labos.platform.internal.db.jooq.Tables.TENANT_KEYSET
import com.labos.platform.nowMicros
import org.jooq.DSLContext
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Each tenant's Tink keyset (ADR-061): AES-256-GCM, made on first use, kept wrapped by [key] with
 * the tenant's ID as associated data, and cached opened for [CACHE_FOR]. A keyset is made in a
 * transaction of its own, so it is stored before anything sealed with it can be, whatever becomes
 * of the caller's transaction; two servers making one at once keep the first.
 */
internal class TenantKeysets(
    private val dsl: DSLContext,
    private val key: KeyEncryptionKey,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) : TenantSecrets {
    private val ownTransaction =
        TransactionTemplate(transactionManager).apply { propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW }
    private val cache = ConcurrentHashMap<TenantId, Cached>()

    override fun seal(
        secret: ByteArray,
        context: String,
    ): ByteArray {
        val tenant = TenantContext.current()
        return aeadOf(tenant).encrypt(secret, associatedData(tenant, context))
    }

    override fun open(
        sealed: ByteArray,
        context: String,
    ): ByteArray {
        val tenant = TenantContext.current()
        return aeadOf(tenant).decrypt(sealed, associatedData(tenant, context))
    }

    private fun aeadOf(tenant: TenantId): Aead {
        val now = clock.instant()
        cache[tenant]?.takeIf { it.until.isAfter(now) }?.let { return it.aead }
        val aead = load(tenant).getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        cache[tenant] = Cached(aead, now.plus(CACHE_FOR))
        return aead
    }

    private fun load(tenant: TenantId): KeysetHandle =
        checkNotNull(
            ownTransaction.execute {
                val wrapped = stored() ?: create(tenant)
                TinkProtoKeysetFormat.parseEncryptedKeyset(wrapped, key.aead, tenant.toString().toByteArray(), RegistryConfiguration.get())
            },
        )

    private fun stored(): ByteArray? =
        dsl.select(TENANT_KEYSET.WRAPPED_KEYSET).from(TENANT_KEYSET).fetchOne(TENANT_KEYSET.WRAPPED_KEYSET)

    private fun create(tenant: TenantId): ByteArray {
        val keyset = KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM, RegistryConfiguration.get())
        val wrapped =
            TinkProtoKeysetFormat.serializeEncryptedKeyset(
                keyset,
                key.aead,
                tenant.toString().toByteArray(),
                RegistryConfiguration.get(),
            )
        dsl
            .insertInto(TENANT_KEYSET)
            .set(TENANT_KEYSET.TENANT_ID, tenant.value)
            .set(TENANT_KEYSET.WRAPPED_KEYSET, wrapped)
            .set(TENANT_KEYSET.KEY_REFERENCE, key.reference)
            .set(TENANT_KEYSET.CREATED_AT, clock.nowMicros().atUtc())
            .onConflictDoNothing()
            .execute()
        return checkNotNull(stored()) { "The tenant's keyset was just stored" }
    }

    private fun associatedData(
        tenant: TenantId,
        context: String,
    ): ByteArray {
        require(CONTEXT_FORMAT.matches(context)) { "A secret's context is <schema>.<table>/<row ID>: $context" }
        return "$tenant|$context".toByteArray()
    }

    private data class Cached(
        val aead: Aead,
        val until: Instant,
    )

    private companion object {
        val CACHE_FOR: Duration = Duration.ofMinutes(5)
        val CONTEXT_FORMAT = Regex("^[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*/[0-9a-f-]{36}$")
    }
}
