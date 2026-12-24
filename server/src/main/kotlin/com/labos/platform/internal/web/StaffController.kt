package com.labos.platform.internal.web

import com.labos.platform.Degree
import com.labos.platform.ETags
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Qualification
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.StaffProfile
import com.labos.platform.StandardRole
import com.labos.platform.Subject
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.app.AddStaffMember
import com.labos.platform.internal.app.ChangeStaffMember
import com.labos.platform.internal.app.CouncilRegistrationForm
import com.labos.platform.internal.app.InvalidStaffCursor
import com.labos.platform.internal.app.NcahpRegistration
import com.labos.platform.internal.app.StaffAccount
import com.labos.platform.internal.app.StaffAddition
import com.labos.platform.internal.app.StaffProfileForm
import com.labos.platform.internal.app.StaffRoster
import com.labos.platform.internal.db.ActiveGrant
import com.labos.platform.internal.db.UserStatus
import com.labos.platform.internal.web.api.StaffApi
import com.labos.platform.internal.web.api.model.NewStaffMember
import com.labos.platform.internal.web.api.model.RoleGrant
import com.labos.platform.internal.web.api.model.StaffMember
import com.labos.platform.internal.web.api.model.StaffName
import com.labos.platform.internal.web.api.model.StaffPage
import com.labos.platform.internal.web.api.model.StaffRole
import com.labos.platform.internal.web.api.model.StaffRoles
import com.labos.platform.internal.web.api.model.StaffStatus
import com.labos.platform.internal.web.api.model.StaffStatusChange
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.Base64
import java.util.Locale
import java.util.UUID
import com.labos.platform.internal.web.api.model.CouncilRegistration as CouncilRegistrationView
import com.labos.platform.internal.web.api.model.Degree as DegreeView
import com.labos.platform.internal.web.api.model.NcahpRegistration as NcahpRegistrationView
import com.labos.platform.internal.web.api.model.Qualification as QualificationView
import com.labos.platform.internal.web.api.model.StaffProfile as StaffProfileView
import com.labos.platform.internal.web.api.model.Subject as SubjectView

/** The lab's staff, as its lab admin manages them (contract: contracts/openapi/platform/platform.yaml). */
@RestController
internal class StaffController(
    private val roster: StaffRoster,
    private val addition: AddStaffMember,
    private val changes: ChangeStaffMember,
) : StaffApi {
    @Requires(PlatformPermissions.VIEW_STAFF, Purpose.STATUTORY)
    override fun listStaff(
        cursor: String?,
        limit: Int,
    ): ResponseEntity<StaffPage> {
        // One more than the page, to know whether another follows. The cursor is the last account shown.
        val found = roster.page(after = cursor?.let(::decodeCursor), limit = limit + 1)
        val page = found.take(limit)
        val next = if (found.size > limit) encodeCursor(page.last().id) else null
        return ResponseEntity.ok(StaffPage(items = page.map { it.toView() }, nextCursor = next))
    }

    @Requires(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
    override fun addStaffMember(
        idempotencyKey: UUID,
        newStaffMember: NewStaffMember,
    ): ResponseEntity<StaffMember> {
        val added = addition.add(idempotencyKey, newStaffMember.toAddition())
        val member = roster.get(UserId(added.body.userId)).toView()
        return IdempotentResponse(added.status, member, added.replayed).toResponseEntity {
            location(URI.create("$STAFF/${it.id}"))
            eTag(ETags.of(it.version))
        }
    }

    @Requires(PlatformPermissions.VIEW_STAFF, Purpose.STATUTORY)
    override fun getStaffMember(userId: UUID): ResponseEntity<StaffMember> = respond(roster.get(UserId(userId)))

    @Requires(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
    override fun changeStaffRoles(
        userId: UUID,
        ifMatch: String,
        staffRoles: StaffRoles,
    ): ResponseEntity<StaffMember> =
        respond(changes.changeRoles(UserId(userId), ETags.expectedVersion(ifMatch), staffRoles.roles.toGrants()))

    @Requires(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
    override fun changeStaffStatus(
        userId: UUID,
        ifMatch: String,
        staffStatusChange: StaffStatusChange,
    ): ResponseEntity<StaffMember> =
        respond(changes.changeStatus(UserId(userId), ETags.expectedVersion(ifMatch), UserStatus.fromCode(staffStatusChange.status.value)))

    @Requires(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
    override fun renameStaffMember(
        userId: UUID,
        ifMatch: String,
        staffName: StaffName,
    ): ResponseEntity<StaffMember> =
        respond(changes.rename(UserId(userId), ETags.expectedVersion(ifMatch), staffName.displayName.trim()))

    @Requires(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
    override fun changeStaffProfile(
        userId: UUID,
        ifMatch: String,
        staffProfile: StaffProfileView,
    ): ResponseEntity<StaffMember> = respond(changes.changeProfile(UserId(userId), ETags.expectedVersion(ifMatch), staffProfile.toForm()))

    @Requires(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
    override fun changeNcahpRegistration(
        userId: UUID,
        ifMatch: String,
        ncahpRegistration: NcahpRegistrationView,
    ): ResponseEntity<StaffMember> =
        respond(
            changes.changeNcahpRegistration(
                UserId(userId),
                ETags.expectedVersion(ifMatch),
                NcahpRegistration.of(ncahpRegistration.number, ncahpRegistration.validUntil),
            ),
        )

    private fun respond(account: StaffAccount): ResponseEntity<StaffMember> =
        ResponseEntity.ok().eTag(ETags.of(account.version)).body(account.toView())

    private fun NewStaffMember.toAddition() =
        StaffAddition(
            displayName = displayName.trim(),
            email = email.trim().lowercase(Locale.ROOT),
            roles = roles.toGrants(),
        )

    private fun StaffProfileView.toForm() =
        StaffProfileForm(
            registeredName = registeredName,
            qualifications =
                qualifications.map {
                    Qualification(checkNotNull(Degree.fromCode(it.degree.value)), checkNotNull(Subject.fromCode(it.subject.value)))
                },
            councilRegistration = councilRegistration?.let { CouncilRegistrationForm(it.council, it.number, it.validUntil) },
        )

    private fun List<RoleGrant>.toGrants(): Set<ActiveGrant> =
        mapTo(LinkedHashSet()) { grant ->
            ActiveGrant(checkNotNull(StandardRole.fromCode(grant.role.value)), grant.siteId?.let(::SiteId))
        }

    private fun StaffAccount.toView() =
        StaffMember(
            id = id.value,
            displayName = displayName,
            email = email,
            status = StaffStatus.forValue(status.code),
            roles = roles.map { RoleGrant(role = StaffRole.forValue(it.role.code), siteId = it.siteId?.value) },
            profile = profile?.toView(),
            ncahpRegistration = ncahpRegistration?.let { NcahpRegistrationView(number = it.number, validUntil = it.validUntil) },
            addedAt = addedAt.atUtc(),
            version = version,
        )

    private fun StaffProfile.toView() =
        StaffProfileView(
            registeredName = registeredName,
            qualifications =
                qualifications.map {
                    QualificationView(degree = DegreeView.forValue(it.degree.code), subject = SubjectView.forValue(it.subject.code))
                },
            councilRegistration =
                councilRegistration?.let { CouncilRegistrationView(council = it.council, number = it.number, validUntil = it.validUntil) },
        )

    private fun encodeCursor(after: UserId): String = Base64.getUrlEncoder().withoutPadding().encodeToString(after.toString().toByteArray())

    private fun decodeCursor(cursor: String): UserId =
        runCatching { UserId(UUID.fromString(String(Base64.getUrlDecoder().decode(cursor)))) }.getOrElse { throw InvalidStaffCursor() }

    private companion object {
        const val STAFF = "/api/v1/platform/staff"
    }
}
