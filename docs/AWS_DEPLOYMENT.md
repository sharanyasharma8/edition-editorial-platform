# AWS deployment roadmap — EDITION

**Status: not implemented.** This repository currently contains no Terraform configuration under `infra/aws/terraform` and no GitHub Actions deployment workflow. The architecture and operational notes below describe a proposed target design only. They are not deployable instructions, and no AWS resources have been provisioned.

Do not create deployment secrets, run an AWS apply, or treat this document as evidence of a working cloud deployment. A deployment implementation must be added, reviewed and validated before this guide can become a runbook.

## Proposed target architecture

The intended deployment design is:

- Application Load Balancer across at least two public subnets.
- Next.js web container and FastAPI AI sidecar in ECS Fargate using `awsvpc`.
- RDS PostgreSQL in private subnets with encryption and backups.
- ElastiCache Redis with in-transit and at-rest encryption and authentication.
- Private, versioned S3 media bucket delivered through CloudFront Origin Access Control.
- ECR repositories with immutable image tags and image scanning.
- Secrets Manager values for the database URL, Redis URL, session secret, cron secret, AI service token and initial CMS credentials.
- CloudWatch log groups and an EventBridge scheduled-publishing task.

The AI service should remain private to the ECS task/network and should not be exposed through the public load balancer. The web readiness endpoint is `/api/health`; process liveness is checked separately at `/api/health/live`. These application endpoints do not provision or configure AWS infrastructure.

## Prerequisites for a future deployment

Before implementing a deployment, the project will need:

1. An AWS account and a dedicated deployment role assumed with GitHub Actions OIDC. Avoid long-lived AWS access keys and apply least privilege.
2. A VPC with at least two public subnets in separate Availability Zones and at least two private subnets in separate Availability Zones. Private workloads need access to ECR, S3, CloudWatch Logs, Secrets Manager and other required AWS APIs through NAT or suitable VPC endpoints.
3. A pre-created S3 bucket for Terraform state, with versioning and server-side encryption. State locking and access policies must be configured and reviewed.
4. For production, a domain, DNS records and an ACM certificate in the same region as the load balancer. Production traffic must use HTTPS.
5. A cost review covering Fargate, the load balancer, RDS, ElastiCache, NAT, CloudFront, ECR, Secrets Manager and CloudWatch.

## GitHub configuration — future implementation only

No deployment workflow currently consumes deployment secrets or variables. Once deployment automation exists and has been reviewed, the likely configuration will include:

- An OIDC role ARN scoped to this repository and protected GitHub Environments.
- A remote Terraform state bucket and network identifiers.
- AWS region, canonical HTTPS site URL and ACM certificate ARN.
- An explicit AI provider selection and disabled-by-default external-processing setting.
- Initial editor/author identity configuration and securely generated credentials.

Do not add actual secret values to this document, source control, workflow logs or issue comments. Production applies should require protected-environment approval.

## Deployment availability

**EDITION cannot currently be deployed to AWS using this repository alone.** The following work is still required:

1. Implement the reviewed Terraform modules and configuration under `infra/aws/terraform`, or document a different infrastructure-as-code location.
2. Add a deployment workflow under `.github/workflows` with OIDC, environment protections, plan review and controlled apply.
3. Add CI validation that targets the real infrastructure directory and validates formatting, initialization and configuration.
4. Test network access, secrets retrieval, database migrations, media delivery, health checks, scheduled publishing, rollback and backup/restore.
5. Update this guide with exact verified workflow names, inputs and operational procedures.

## Operational considerations for the proposed design

- ECS tasks in private subnets need NAT or suitable VPC endpoints for image pulls, secret retrieval, logs and any required outbound calls. See AWS's [ECS VPC endpoint guidance](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/vpc-endpoints.html) and [Fargate networking guidance](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/fargate-task-networking.html).
- For multi-task rollouts, run database migrations and seeding as a dedicated one-off release task rather than on every web-container start.
- Scheduled publishing requires a separately configured scheduler and secure invocation of the `CRON_SECRET`-protected endpoint.
- Initial credentials must be generated, retrieved securely and rotated after first use.
- No AWS account, VPC, state bucket, certificate, custom domain, cloud resource or live production URL is included in this repository snapshot.
