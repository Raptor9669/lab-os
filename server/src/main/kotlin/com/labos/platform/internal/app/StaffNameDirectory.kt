package com.labos.platform.internal.app

import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.platform.internal.db.AppUserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Answers other modules with the names of the current lab's staff. */
@Service
internal class StaffNameDirectory(
    private val users: AppUserRepository,
) : StaffNames {
    @Transactional(readOnly = true)
    override fun of(users: Collection<UserId>): Map<UserId, String> = this.users.displayNames(users.toSet())
}
