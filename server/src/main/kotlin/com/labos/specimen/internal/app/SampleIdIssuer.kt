package com.labos.specimen.internal.app

import com.labos.platform.Ids
import com.labos.platform.SiteId
import com.labos.specimen.internal.db.SampleIdBlock
import com.labos.specimen.internal.db.SampleIdBlockRepository
import com.labos.specimen.internal.domain.SampleId
import com.labos.specimen.internal.domain.SampleIdsUsedUp
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * Draws sample IDs from each site's block (REQ-SPEC-001, ADR-041), in the transaction of the use
 * case whose samples take them: one that rolls back draws nothing.
 */
@Component
internal class SampleIdIssuer(
    private val blocks: SampleIdBlockRepository,
    private val properties: SpecimenProperties,
) {
    /** The next [count] sample IDs of [site], in order, taking the site's next block when its block is used up. */
    fun draw(
        site: SiteId,
        count: Int,
        now: Instant,
    ): List<SampleId> {
        blocks.lockSite(site)
        val drawn = mutableListOf<SampleId>()
        while (drawn.size < count) {
            val block = blocks.open(site) ?: allocate(site, now)
            val serials = generateSequence(block.next) { it + 1 }.takeWhile { it <= block.last }.take(count - drawn.size).toList()
            blocks.drawn(block.id, serials.last())
            drawn += serials.map(SampleId::of)
        }
        return drawn
    }

    /** A new block for [site], after the lab's last. */
    private fun allocate(
        site: SiteId,
        now: Instant,
    ): SampleIdBlock {
        blocks.lockLab()
        val first = blocks.lastAllocated() + 1
        if (first > SampleId.MAX_SERIAL) throw SampleIdsUsedUp()
        val last = minOf(first.toLong() + properties.blockSize - 1, SampleId.MAX_SERIAL.toLong()).toInt()
        val block = SampleIdBlock(Ids.new(), first, last, lastDrawn = null)
        blocks.insert(site, block, now)
        return block
    }
}
