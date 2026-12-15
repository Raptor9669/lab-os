package com.labos.identity

import com.labos.identity.internal.domain.NameNormaliser

/** Patients' names in the forms other modules print them in. */
object PatientNames {
    /**
     * [name] in capital ASCII letters, for a printer whose fonts have only those, such as a label
     * printer's (ADR-042): a word typed in Latin letters as it was typed, without its accents; a
     * word in another script as it is said, "राहुल शर्मा" as "RAHUL SARMA".
     */
    fun inCapitalLatin(name: String): String = NameNormaliser.inCapitalLatin(name)
}
