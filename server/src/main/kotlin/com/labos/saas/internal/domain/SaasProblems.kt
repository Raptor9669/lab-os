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

/** A move at once takes away something the lab has paid for until its renewal (ADR-146). */
internal class PlanMoveLosesFeatures :
    BusinessRuleViolation("SAAS_PLAN_MOVE_LOSES", "At once, a lab moves only to a plan with everything it has now")

/** A compliance feature is in every LIS plan: it is neither added for a lab nor left out (REQ-SAAS-005). */
internal class ComplianceNotForSale :
    BusinessRuleViolation("SAAS_FEATURE_IN_EVERY_PLAN", "Every LIS plan includes this feature; it can't be changed for one lab")

/** No module declares a feature or limit with this key. */
internal class UnknownEntitlement(
    key: String,
) : InvalidInput("SAAS_ENTITLEMENT_UNKNOWN", "No feature or limit $key")

/** The export can't be downloaded: it is still being prepared, it failed, or its 7 days are over (ADR-091). */
internal class TenantExportNotReady : StateConflict("SAAS_EXPORT_NOT_READY", "The export is not ready to download")
