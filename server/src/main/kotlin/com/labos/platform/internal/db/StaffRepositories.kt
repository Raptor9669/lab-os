package com.labos.platform.internal.db

import com.labos.platform.Ids
import com.labos.platform.SiteChange
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.internal.db.jooq.Tables.APP_USER
import com.labos.platform.internal.db.jooq.Tables.ROLE_GRANT
import com.labos.platform.internal.db.jooq.Tables.SITE
import com.labos.platform.internal.db.jooq.tables.records.AppUserRecord
import com.labos.platform.internal.db.jooq.tables.records.SiteRecord
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.Locale
import java.util.UUID

/** Sites of the current tenant. Row-level security limits every query to that tenant. */
@Repository
internal class SiteRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        id: SiteId,
        code: String,
        name: String,
        stateCode: String,
        pincode: String,
        at: OffsetDateTime,
        by: UUID?,
    ) {
        dsl
            .insertInto(SITE)
            .set(SITE.ID, id.value)
            .set(SITE.TENANT_ID, TenantContext.current().value)
            .set(SITE.CODE, code)
            .set(SITE.NAME, name)
            .set(SITE.STATE_CODE, stateCode)
            .set(SITE.PINCODE, pincode)
            .set(SITE.STATUS, "active")
            .set(SITE.CREATED_AT, at)
            .set(SITE.CREATED_BY, by)
            .set(SITE.UPDATED_AT, at)
            .set(SITE.UPDATED_BY, by)
            .set(SITE.VERSION, 1)
            .execute()
    }

    fun findAll(): List<SiteRecord> = dsl.selectFrom(SITE).orderBy(SITE.CODE).fetch()

    fun findById(id: SiteId): SiteRecord? = dsl.selectFrom(SITE).where(SITE.ID.eq(id.value)).fetchOne()

    /** Holds the lab's sites still until the transaction ends, for a rule about all of them. */
    fun lockAll() {
        dsl
            .select(
                DSL.field("pg_advisory_xact_lock(hashtextextended({0}, 0))", Any::class.java, "platform.sites:${TenantContext.current()}"),
            )
            .fetch()
    }

    /**
     * Makes [change] to [id], if it is still at [expectedVersion]; false if not. [clearStateDetails] takes
     * away what its old state gave it: its registration number and GSTIN.
     */
    fun change(
        id: SiteId,
        change: SiteChange,
        clearStateDetails: Boolean,
        expectedVersion: Int,
        at: OffsetDateTime,
        by: UUID?,
    ): Boolean =
        dsl
            .update(SITE)
            .set(SITE.NAME, change.name)
            .set(SITE.STATE_CODE, change.stateCode)
            .set(SITE.PINCODE, change.pincode)
            .set(SITE.STATUS, if (change.open) "active" else "closed")
            .set(SITE.REGISTRATION_NUMBER, if (clearStateDetails) DSL.castNull(SITE.REGISTRATION_NUMBER) else SITE.REGISTRATION_NUMBER)
            .set(SITE.GSTIN, if (clearStateDetails) DSL.castNull(SITE.GSTIN) else SITE.GSTIN)
            .set(SITE.UPDATED_AT, at)
            .set(SITE.UPDATED_BY, by)
            .set(SITE.VERSION, SITE.VERSION.plus(1))
            .where(SITE.ID.eq(id.value).and(SITE.VERSION.eq(expectedVersion)))
            .execute() == 1

    /** Sets the details documents print about [id], if it is still at [expectedVersion]; false if not. */
    fun updateDetails(
        id: SiteId,
        address: String?,
        registrationNumber: String?,
        gstin: String?,
        expectedVersion: Int,
        at: OffsetDateTime,
        by: UUID?,
    ): Boolean =
        dsl
            .update(SITE)
            .set(SITE.ADDRESS, address)
            .set(SITE.REGISTRATION_NUMBER, registrationNumber)
            .set(SITE.GSTIN, gstin)
            .set(SITE.UPDATED_AT, at)
            .set(SITE.UPDATED_BY, by)
            .set(SITE.VERSION, SITE.VERSION.plus(1))
            .where(SITE.ID.eq(id.value).and(SITE.VERSION.eq(expectedVersion)))
            .execute() == 1
}

/** Staff accounts of the current tenant. */
@Repository
internal class AppUserRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        id: UserId,
        subject: String,
        displayName: String,
        email: String?,
        at: OffsetDateTime,
        by: UUID?,
    ) {
        dsl
            .insertInto(APP_USER)
            .set(APP_USER.ID, id.value)
            .set(APP_USER.TENANT_ID, TenantContext.current().value)
            .set(APP_USER.SUBJECT, subject)
            .set(APP_USER.DISPLAY_NAME, displayName)
            .set(APP_USER.EMAIL, email)
            .set(APP_USER.STATUS, UserStatus.ACTIVE.code)
            .set(APP_USER.CREATED_AT, at)
            .set(APP_USER.CREATED_BY, by)
            .set(APP_USER.UPDATED_AT, at)
            .set(APP_USER.UPDATED_BY, by)
            .set(APP_USER.VERSION, 1)
            .execute()
    }

    fun findBySubject(subject: String): AppUserRecord? = dsl.selectFrom(APP_USER).where(APP_USER.SUBJECT.eq(subject)).fetchOne()

    fun findById(id: UserId): AppUserRecord? = dsl.selectFrom(APP_USER).where(APP_USER.ID.eq(id.value)).fetchOne()

    /** The display names of [ids], by ID; an ID of no account of this tenant is left out. */
    fun displayNames(ids: Collection<UserId>): Map<UserId, String> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(APP_USER.ID, APP_USER.DISPLAY_NAME)
                .from(APP_USER)
                .where(APP_USER.ID.`in`(ids.map { it.value }))
                .fetch { (id, name) -> UserId(id) to name }
                .toMap()
        }

    /** The account added with [email], whatever its case. */
    fun findByEmail(email: String): AppUserRecord? =
        dsl.selectFrom(APP_USER).where(DSL.lower(APP_USER.EMAIL).eq(email.lowercase(Locale.ROOT))).fetchOne()

    /**
     * Up to [limit] accounts in name order, after [after] when it is given. Null when [after] is no
     * account of the tenant, so the cursor can't have come from an earlier page.
     */
    fun page(
        after: UserId?,
        limit: Int,
    ): List<AppUserRecord>? {
        val sortName = DSL.lower(APP_USER.DISPLAY_NAME)
        val start =
            after?.let { id ->
                val anchor = findById(id) ?: return null
                DSL.row(sortName, APP_USER.ID).gt(DSL.row(DSL.lower(DSL.`val`(anchor.displayName)), DSL.`val`(anchor.id)))
            } ?: DSL.noCondition()
        return dsl
            .selectFrom(APP_USER)
            .where(start)
            .orderBy(sortName, APP_USER.ID)
            .limit(limit)
            .fetch()
    }

    /** The active accounts: what the plan's limit on users counts. */
    fun countActive(): Long = dsl.fetchCount(APP_USER, APP_USER.STATUS.eq(UserStatus.ACTIVE.code)).toLong()

    /** The active accounts that hold [role], at any site. */
    fun countActiveHolding(role: StandardRole): Int =
        dsl.fetchCount(
            APP_USER,
            APP_USER.STATUS.eq(UserStatus.ACTIVE.code).andExists(
                DSL
                    .selectOne()
                    .from(ROLE_GRANT)
                    .where(ROLE_GRANT.TENANT_ID.eq(APP_USER.TENANT_ID))
                    .and(ROLE_GRANT.USER_ID.eq(APP_USER.ID))
                    .and(ROLE_GRANT.ROLE.eq(role.code))
                    .and(ROLE_GRANT.REVOKED_AT.isNull),
            ),
        )

    /**
     * Records a change to the account at [expectedVersion], setting [status] when it is given, and
     * moves it to the next version. False when the account is at another version.
     */
    fun update(
        id: UserId,
        expectedVersion: Int,
        status: UserStatus?,
        at: OffsetDateTime,
        by: UUID?,
    ): Boolean {
        val change =
            dsl
                .update(APP_USER)
                .set(APP_USER.UPDATED_AT, at)
                .set(APP_USER.UPDATED_BY, by)
                .set(APP_USER.VERSION, APP_USER.VERSION.plus(1))
        return (status?.let { change.set(APP_USER.STATUS, it.code) } ?: change)
            .where(APP_USER.ID.eq(id.value))
            .and(APP_USER.VERSION.eq(expectedVersion))
            .execute() == 1
    }

    /** Names the account at [expectedVersion] [displayName]; false when it has moved on. */
    fun rename(
        id: UserId,
        expectedVersion: Int,
        displayName: String,
        at: OffsetDateTime,
        by: UUID?,
    ): Boolean =
        dsl
            .update(APP_USER)
            .set(APP_USER.DISPLAY_NAME, displayName)
            .set(APP_USER.UPDATED_AT, at)
            .set(APP_USER.UPDATED_BY, by)
            .set(APP_USER.VERSION, APP_USER.VERSION.plus(1))
            .where(APP_USER.ID.eq(id.value))
            .and(APP_USER.VERSION.eq(expectedVersion))
            .execute() == 1

    /**
     * Holds the tenant's staff still until the transaction ends, so two changes at once can't both
     * pass a check that only one of them may, such as the plan's limit or keeping a lab admin.
     */
    fun lockStaff() {
        dsl
            .select(
                DSL.field("pg_advisory_xact_lock(hashtextextended({0}, 0))", Any::class.java, "platform.staff:${TenantContext.current()}"),
            )
            .fetch()
    }
}

internal enum class UserStatus(
    val code: String,
) {
    ACTIVE("active"),
    DEACTIVATED("deactivated"),
    ;

    companion object {
        fun fromCode(code: String): UserStatus = entries.first { it.code == code }
    }
}

/** A role a user holds, for one site or, when [siteId] is null, for every site. */
internal data class ActiveGrant(
    val role: StandardRole,
    val siteId: SiteId?,
)

/** Role grants of the current tenant. Revoking keeps the row, so the audit trail stays complete. */
@Repository
internal class RoleGrantRepository(
    private val dsl: DSLContext,
) {
    fun grant(
        userId: UserId,
        role: StandardRole,
        siteId: SiteId?,
        at: OffsetDateTime,
        by: UUID?,
    ): UUID {
        val id = Ids.new()
        dsl
            .insertInto(ROLE_GRANT)
            .set(ROLE_GRANT.ID, id)
            .set(ROLE_GRANT.TENANT_ID, TenantContext.current().value)
            .set(ROLE_GRANT.USER_ID, userId.value)
            .set(ROLE_GRANT.ROLE, role.code)
            .set(ROLE_GRANT.SITE_ID, siteId?.value)
            .set(ROLE_GRANT.GRANTED_AT, at)
            .set(ROLE_GRANT.GRANTED_BY, by)
            .execute()
        return id
    }

    /** Revokes the grant, keeping its row for the audit trail. */
    fun revoke(
        id: UUID,
        at: OffsetDateTime,
        by: UUID?,
    ) {
        dsl
            .update(ROLE_GRANT)
            .set(ROLE_GRANT.REVOKED_AT, at)
            .set(ROLE_GRANT.REVOKED_BY, by)
            .where(ROLE_GRANT.ID.eq(id))
            .and(ROLE_GRANT.REVOKED_AT.isNull)
            .execute()
    }

    /**
     * The grants not revoked of each of [userIds], by their IDs, whether or not the user is active:
     * a deactivated user keeps theirs, to hold again once reactivated.
     */
    fun unrevokedGrantsOf(userIds: Collection<UserId>): Map<UserId, Map<UUID, ActiveGrant>> =
        dsl
            .select(ROLE_GRANT.USER_ID, ROLE_GRANT.ID, ROLE_GRANT.ROLE, ROLE_GRANT.SITE_ID)
            .from(ROLE_GRANT)
            .where(ROLE_GRANT.USER_ID.`in`(userIds.map { it.value }))
            .and(ROLE_GRANT.REVOKED_AT.isNull)
            .orderBy(ROLE_GRANT.GRANTED_AT, ROLE_GRANT.ID)
            .fetch()
            .mapNotNull { (userId, id, role, siteId) ->
                StandardRole.fromCode(role)?.let { UserId(userId) to (id to ActiveGrant(it, siteId?.let(::SiteId))) }
            }.groupBy({ it.first }, { it.second })
            .mapValues { (_, grants) -> grants.toMap(LinkedHashMap()) }

    /** The active users who hold one of [roles] for [site], or for every site. */
    fun activeHoldersOf(
        roles: Collection<StandardRole>,
        site: SiteId,
    ): Set<UserId> =
        dsl
            .selectDistinct(ROLE_GRANT.USER_ID)
            .from(ROLE_GRANT)
            .join(APP_USER)
            .on(APP_USER.TENANT_ID.eq(ROLE_GRANT.TENANT_ID).and(APP_USER.ID.eq(ROLE_GRANT.USER_ID)))
            .where(ROLE_GRANT.ROLE.`in`(roles.map { it.code }))
            .and(ROLE_GRANT.SITE_ID.isNull.or(ROLE_GRANT.SITE_ID.eq(site.value)))
            .and(ROLE_GRANT.REVOKED_AT.isNull)
            .and(APP_USER.STATUS.eq(UserStatus.ACTIVE.code))
            .fetchSet { UserId(it.value1()) }

    /** The active grants of an active user. A deactivated user has none. */
    fun activeGrantsOf(userId: UserId): List<ActiveGrant> =
        dsl
            .select(ROLE_GRANT.ROLE, ROLE_GRANT.SITE_ID)
            .from(ROLE_GRANT)
            .join(APP_USER)
            .on(APP_USER.TENANT_ID.eq(ROLE_GRANT.TENANT_ID).and(APP_USER.ID.eq(ROLE_GRANT.USER_ID)))
            .where(ROLE_GRANT.USER_ID.eq(userId.value))
            .and(ROLE_GRANT.REVOKED_AT.isNull)
            .and(APP_USER.STATUS.eq(UserStatus.ACTIVE.code))
            .fetch()
            .mapNotNull { (role, siteId) ->
                StandardRole.fromCode(role)?.let { ActiveGrant(it, siteId?.let(::SiteId)) }
            }
}
