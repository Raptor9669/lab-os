package com.labos.reporting.internal.app

import com.labos.connect.DeviceMessageRefused
import com.labos.connect.SigningHelperReceiver
import com.labos.connect.protocol.DeclineReason
import com.labos.platform.ApplicationProblem
import com.labos.reporting.ReportId
import com.labos.reporting.internal.domain.InvalidSignBatch
import com.labos.reporting.internal.domain.SignBatchClosed
import com.labos.reporting.internal.domain.SignBatchStatus
import com.labos.reporting.internal.domain.SignatureInvalid
import com.labos.reporting.internal.domain.SigningCertificateChanged
import org.springframework.stereotype.Component
import java.security.cert.X509Certificate
import java.util.UUID

/**
 * What signatories' signing helpers send about signing (REQ-REPT-007, REQ-REPT-010, ADR-049), taken
 * by the use cases as the signatory acting through their helper. A refusal goes back to the helper
 * with the problem's words, for the signatory to read there. Signatures the server refuses close
 * their batch as failed, as signing it again would be refused the same way; a repeat of signatures
 * that completed their batch is taken again without signing anything twice.
 */
@Component
internal class SigningHelperMessages(
    private val register: RegisterSigningCertificate,
    private val complete: CompleteSignBatch,
) : SigningHelperReceiver {
    override fun certificateOffered(chain: List<X509Certificate>) {
        refusing { register.register(chain) }
    }

    override fun signed(
        batchId: UUID,
        certificate: X509Certificate,
        signatures: Map<UUID, ByteArray>,
    ) {
        refusing {
            try {
                complete.complete(batchId, certificate, signatures.map { (report, value) -> ReportSignature(ReportId(report), value) })
            } catch (closed: SignBatchClosed) {
                if (complete.status(batchId) != SignBatchStatus.COMPLETED) throw closed
            } catch (refused: SignatureInvalid) {
                throw failed(batchId, refused)
            } catch (refused: SigningCertificateChanged) {
                throw failed(batchId, refused)
            } catch (refused: InvalidSignBatch) {
                throw failed(batchId, refused)
            }
        }
    }

    override fun declined(
        batchId: UUID,
        reason: DeclineReason,
        detail: String?,
    ) {
        refusing { complete.close(batchId, SignBatchStatus.DECLINED, reason.name.lowercase(), detail) }
    }

    /** Closes [batchId] as failed with [problem]'s code, and gives [problem] back to throw. */
    private fun failed(
        batchId: UUID,
        problem: ApplicationProblem,
    ): ApplicationProblem {
        complete.close(batchId, SignBatchStatus.FAILED, problem.code)
        return problem
    }

    private fun refusing(work: () -> Unit) {
        try {
            work()
        } catch (problem: ApplicationProblem) {
            throw DeviceMessageRefused(problem.message.orEmpty(), problem)
        }
    }
}
