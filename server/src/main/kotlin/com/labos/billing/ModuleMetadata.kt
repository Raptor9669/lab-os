package com.labos.billing

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

/**
 * Bills of Supply and the payments against them (implementation guide §22.12). So far: a visit's
 * bill is issued at once, numbered per site and financial year with no gaps, and paid by cash,
 * capped by law, by UPI recorded by hand (ADR-040), by card or bank transfer with its reference
 * (ADR-120), or by a UPI QR for the exact amount through the lab's own gateway, recorded when
 * the gateway confirms it (ADR-062). A bill copies the rate card its visit was priced on
 * (ADR-051), and shows each package at its price with its tests beneath (ADR-052). A visit's
 * discount is settled before its bill: approved at once within the requester's limit, and
 * otherwise by someone else whose limit covers it; the bill takes it (ADR-053). A patient pays
 * an advance at a site, with a receipt numbered for it, and spends it on their bills; the bills
 * still due are listed by site or patient (ADR-054). Money goes back by a refund with a reason
 * and approval, numbered when issued; one may cancel its bill, which keeps its number and owes
 * nothing (ADR-055). Each staff member closes their day at a site against the records, with a
 * reason for any difference, and a closed day takes no more of their money there (ADR-056).
 * The desk may tell a patient by WhatsApp or SMS what their bill came to (ADR-159).
 * Neither a bill, a payment nor an advance changes. Other modules ask what is due on a visit
 * (ADR-072).
 *
 * Still to come: tax invoices.
 *
 * This package is the module's public API; everything under `internal` is hidden.
 */
@PackageInfo
@ApplicationModule(
    displayName = "Billing",
    allowedDependencies = [
        "platform", "integration", "integration :: events", "identity", "consent", "pricing", "orders", "orders :: events",
    ],
)
class ModuleMetadata
