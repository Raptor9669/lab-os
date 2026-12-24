package com.labos.billing.internal.domain

import com.labos.platform.FieldError

/** How a site's bill wording is written (ADR-135). */
internal object BillWordings {
    const val MAX_STATEMENT = 300
    const val MAX_STATEMENT_LINES = 4

    /** A Services Accounting Code: chapter 99, then a heading, group or service. */
    private val SAC = Regex("^99[0-9]{2,4}$")
    private val SPACES = Regex("\\s+")

    /** [wording] as bills print it: trimmed, with what is empty as none; or every reason it can't be kept. */
    fun checked(wording: BillWording): BillWording {
        val sac = wording.sacCode?.trim()?.takeIf { it.isNotEmpty() }
        val lines =
            wording.statement
                .orEmpty()
                .lines()
                .map { it.trim().replace(SPACES, " ") }
                .filter { it.isNotEmpty() }
        val statement = lines.joinToString("\n")
        val errors =
            listOfNotNull(
                if (sac != null && !SAC.matches(sac)) FieldError("sacCode", "Format") else null,
                if (lines.size > MAX_STATEMENT_LINES || statement.length > MAX_STATEMENT) FieldError("statement", "Size") else null,
            )
        if (errors.isNotEmpty()) throw InvalidBillWording(errors)
        return BillWording(sac, statement.takeIf { it.isNotEmpty() })
    }
}
