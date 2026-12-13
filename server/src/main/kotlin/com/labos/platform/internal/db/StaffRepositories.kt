package com.labos.platform.internal.db

import com.labos.platform.Ids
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
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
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
}

internal enum class UserStatus(
    val code: String,
) {
    ACTIVE("active"),
    DEACTIVATED("deactivated"),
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
