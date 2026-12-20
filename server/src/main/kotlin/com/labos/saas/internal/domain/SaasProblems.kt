package com.labos.saas.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.InvalidInput
import com.labos.platform.StateConflict

/** The plan catalogue has no plan with this code. */
internal class UnknownPlan(
    plan: String,
) : InvalidInput("SAAS_PLAN_UNKNOWN", "No plan $plan")

/** The lab is already on a plan: change it instead. */
internal class AlreadySubscribed : StateConflict("SAAS_ALREADY_SUBSCRIBED", "The lab is already on a plan")

/** The lab is on no plan yet: start one first. */
internal class NotSubscribed : StateConflict("SAAS_NOT_SUBSCRIBED", "The lab is on no plan")

/** A subscription's renewal date must be after today. */
internal class RenewalNotInFuture : BusinessRuleViolation("SAAS_RENEWAL_NOT_IN_FUTURE", "The renewal date must be after today")

/** A renewal moves the end of the term on: to a date after today and after the term the lab has. */
internal class RenewalNotLater :
    BusinessRuleViolation("SAAS_RENEWAL_NOT_LATER", "The new term must end after today and after the term the lab has")

/** An override needs a reason, and an end after its start. */
internal class InvalidOverride(
    message: String,
) : InvalidInput("SAAS_OVERRIDE_INVALID", message)

/** The export can't be downloaded: it is still being prepared, it failed, or its 7 days are over (ADR-091). */
internal class TenantExportNotReady : StateConflict("SAAS_EXPORT_NOT_READY", "The export is not ready to download")
