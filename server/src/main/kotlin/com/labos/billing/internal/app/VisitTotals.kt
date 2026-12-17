package com.labos.billing.internal.app

import com.labos.orders.VisitSummary
import com.labos.platform.Paise
import com.labos.platform.total

/** The visit's tests' and packages' prices together: what its bill's subtotal will be. */
internal fun VisitSummary.subtotal(): Paise = (items.mapNotNull { it.amount } + packages.map { it.amount }).total()
