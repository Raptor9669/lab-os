package com.labos.labconnect.agent

import com.labos.labconnect.agent.analyzers.AnalyzerHub
import com.labos.labconnect.common.Backoff
import com.labos.labconnect.common.ChannelLoop
import com.labos.labconnect.common.ChannelTarget
import java.time.Clock

/**
 * Lab Connect's agent (guide §11.2, ADR-042, ADR-043): it keeps the channel open, and its
 * analyzers running throughout, whether or not the channel is open.
 */
internal class Agent(
    private val home: AgentHome,
    private val printers: PrinterPort,
    private val documents: DocumentPort,
    private val clock: Clock,
    private val version: String,
    private val backoff: Backoff = Backoff(),
) {
    @Volatile
    private var loop: ChannelLoop<AgentSession>? = null

    /** Runs until [stop]. */
    fun run() {
        val handled = HandledJobs(home.handledJobsFile, clock)
        AnalyzerHub(home.analyzerFiles, clock).use { analyzers ->
            val channel =
                ChannelLoop(
                    target = { ChannelTarget(home.settings().channelUrl, home.credentials()) },
                    newSession = { outbox ->
                        AgentSession(outbox, home, home.credentials(), printers, documents, handled, analyzers, clock, version)
                    },
                    clock = clock,
                    backoff = backoff,
                )
            loop = channel
            // An analyzer message was kept: it goes to the cloud now, if the cloud has welcomed the agent.
            analyzers.journal.listener = { channel.later(AgentSession::sendJournal) }
            analyzers.start()
            channel.run()
        }
    }

    fun stop() {
        loop?.stop()
    }
}
