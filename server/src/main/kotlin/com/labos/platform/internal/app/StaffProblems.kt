package com.labos.platform.internal.app

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.InvalidInput

/** The person is already on the lab's staff: change their roles, or reactivate them, instead. */
internal class StaffMemberExists : BusinessRuleViolation("PLATFORM_STAFF_MEMBER_EXISTS", "That person is already on the lab's staff")

/** The change would leave the lab with no active lab admin to manage its staff. */
internal class LastLabAdmin : BusinessRuleViolation("PLATFORM_LAST_LAB_ADMIN", "The lab needs at least one active lab admin")

/** Nobody deactivates their own account; another lab admin does. */
internal class SelfDeactivation : BusinessRuleViolation("PLATFORM_SELF_DEACTIVATION", "Nobody can deactivate their own account")

/** Whoever manages staff manages them for the whole lab. */
internal class LabAdminForOneSite : BusinessRuleViolation("PLATFORM_LAB_ADMIN_FOR_ONE_SITE", "The lab admin role is for every site")

/** A role for every site already covers each one. */
internal class OverlappingGrants :
    BusinessRuleViolation("PLATFORM_ROLE_GRANTS_OVERLAP", "A role for every site can't also be given for one site")

/** A role is for a site the lab doesn't have, or has closed. */
internal class UnknownSite : BusinessRuleViolation("PLATFORM_SITE_UNKNOWN", "A role is for a site the lab doesn't have open")

internal class InvalidStaffCursor : InvalidInput("PLATFORM_STAFF_CURSOR_INVALID", "The cursor doesn't come from a previous page of staff")
