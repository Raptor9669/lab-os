package com.labos.catalog.internal.app

import com.labos.catalog.internal.db.TestRepository
import com.labos.catalog.internal.domain.TestSetRules
import com.labos.catalog.internal.domain.TestSetSettings
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import org.springframework.stereotype.Component
import java.util.UUID

/** A test of a package or panel, by its code, with its active version's name; null when it has none, so it can't be ordered. */
internal data class TestSetMember(
    val id: UUID,
    val code: String,
    val activeName: String?,
)

/** The tests of the lab's packages and panels, as the catalogue has them now. */
@Component
internal class TestSetMembers(
    private val tests: TestRepository,
) {
    /** [settings], checked against the lab's tests, or the problem [invalid] makes of what is wrong with them. */
    fun checked(
        settings: TestSetSettings,
        invalid: (List<FieldError>) -> InvalidInput,
    ): TestSetSettings {
        val ids = settings.tests.distinct()
        val orderable = if (ids.isEmpty()) emptySet() else tests.activeVersions(ids).map { it.id.value }.toSet()
        return TestSetRules.checked(settings, orderable, invalid)
    }

    /** Each of [ids], the lab's tests, by ID. */
    fun of(ids: Collection<UUID>): Map<UUID, TestSetMember> {
        val wanted = ids.distinct()
        if (wanted.isEmpty()) return emptyMap()
        val codes = tests.codes(wanted)
        val active = tests.activeVersions(wanted).associateBy { it.id.value }
        return wanted.associateWith { TestSetMember(it, codes[it].orEmpty(), active[it]?.name) }
    }
}
