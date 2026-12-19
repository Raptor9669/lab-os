package com.labos.connect.internal

import com.labos.platform.TenantExportPart
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Connect's share of the tenant export (ADR-091): its tables, less the hashes of enrolment and
 * pairing codes, and the transient payloads of device messages and print jobs, whose reports the
 * export holds as signed PDFs.
 */
@Configuration(proxyBeanMethods = false)
internal class ConnectExportConfiguration {
    @Bean
    fun connectExportPart(): TenantExportPart =
        TenantExportPart(
            "connect",
            "connect",
            excludedColumns =
                setOf(
                    "enrolment_code.code_hash",
                    "pairing.code_hash",
                    "device_message.payload",
                    "print_job.data",
                ),
        )
}
