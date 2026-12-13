# ADR-009: Hosting on AWS in India, with the web apps served by the server

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §1, §4.2, §6.1 principles 9 and 11, §6.5, §6.6, §7.3, §14 Q6; implementation guide v1.0 §2 rows 1 and 17, §9.1, §12.1, §15, §16.1

## Context

Lab OS runs on managed services in an Indian cloud region, with disaster recovery in a second Indian region (plan §1, §6.1 principle 9). One developer can't run infrastructure by hand, so managed PostgreSQL, containers, storage and messaging come first (plan §6.1 principle 11). The provider was to be judged on two Indian regions, managed PostgreSQL, object lock and cost (plan §14 Q6).

## Decision

- Host on AWS: Mumbai (`ap-south-1`) primary and Hyderabad (`ap-south-2`) for disaster recovery, using ECS on Fargate, RDS for PostgreSQL, S3 with Object Lock, and KMS (guide §2 row 1, §15.3).
- A service control policy denies every other region, apart from global services such as IAM and Route 53 (guide §15.1).
- Separate AWS accounts for management, staging, production and a log archive (guide §15.1).
- Infrastructure as code with OpenTofu (plan §7.3; guide §15.3).
- The server serves the web apps itself. There is no CDN (guide §2 row 17, §9.1).

## Consequences

- Everything the plan needs is a managed service there, and the app, Keycloak and the PDF renderer all run the same way (guide §2 row 1).
- The web apps share the API's origin, so there is no CORS and the session cookie is first-party. All traffic ends in Mumbai (guide §2 row 17, §9.1).
- Data-loss limit (RPO ≤ 5 min): an RDS cross-region replica and S3 replication to Hyderabad. Recovery time (RTO ≤ 4 h): promote the replica, apply the `dr` environment, switch DNS (guide §15.4; plan §6.6).
- A full failover is rehearsed once a year, on top of the quarterly restore drill (guide §15.4).
- Telemetry goes to CloudWatch in Mumbai (guide §16.1).
- Cloud clocks use the Amazon Time Sync Service. Whether that meets CERT-In's NIC/NPL rule is to be confirmed with the auditor in Phase 0 (guide §16.1; plan §6.5).
- AWS is a sub-processor and goes on the list (plan §4.2; guide §12.1).
- Costs are estimated in Phase 0 and watched with AWS Budgets alerts in every account (guide §15.6).
