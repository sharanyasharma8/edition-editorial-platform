# AWS deployment — EDITION

**Status: deployment automation and infrastructure code are implemented; no AWS resources have been provisioned and no live deployment has been performed.** Use the manual GitHub Actions workflow only after the account, network, domain, cost and access prerequisites below are ready.

The deploy workflow is manual-only, uses GitHub OIDC short-lived credentials, and targets protected GitHub Environments. Production should require environment approval. Do not add long-lived AWS access keys to GitHub.

## What Terraform provisions

The stack in [infra/aws/terraform](../infra/aws/terraform/README.md) provisions:

- Public Application Load Balancer with HTTP-to-HTTPS redirect, ACM certificate, AWS WAF managed rule groups and per-IP rate limiting, and a private ECS target.
- Private ECS Fargate service with Next.js and the FastAPI AI sidecar in a single task.
- A separate one-off release task for `prisma migrate deploy` and the idempotent initial CMS seed.
- EventBridge scheduled ECS tasks that invoke scheduled publication every five minutes.
- Encrypted RDS PostgreSQL, private subnet group and automated backups. Production uses a Multi-AZ DB instance.
- TLS- and AUTH-protected ElastiCache Redis. Production uses a two-node replication group with automatic failover.
- Private versioned S3 media bucket delivered through CloudFront Origin Access Control.
- Immutable ECR repositories with image scanning, Secrets Manager values, CloudWatch logs and optional SNS alarm email.

The stack deliberately does **not** create a VPC, NAT gateways, ACM certificate, DNS hosted zone or remote Terraform state bucket. Those need to be selected and approved for the target AWS account.

## Required AWS prerequisites

Before dispatching the workflow, prepare:

1. **AWS account and region.** The default region is `ap-south-1`; use the same region for the RDS/Redis resources and ACM certificate. Check current service availability and pricing in the selected region.
2. **VPC and subnets.** Provide at least two public subnets in different Availability Zones and at least two private subnets in different Availability Zones. Public subnets need an Internet Gateway route. Private subnets need NAT egress or suitable VPC endpoints for ECR API/DKR, S3, CloudWatch Logs and Secrets Manager. The scheduled publisher also calls the HTTPS application hostname, so its private subnet needs outbound connectivity to the public ALB hostname (normally NAT).
3. **Domain and TLS.** Create the application DNS name and request/validate an ACM certificate for that exact name in the ALB region. Provide the certificate ARN. When using Route 53, provide the hosted-zone ID and the stack creates an A alias; otherwise create an A/ALIAS record to the ALB DNS output yourself.
4. **Remote state bucket.** Pre-create an S3 bucket in the same region for Terraform state. Enable bucket versioning and default encryption; restrict access to the deployment role. Terraform 1.10+ uses the S3 native lock file (`use_lockfile=true`). Do not disable state locking or share a state key between environments.
5. **Cost approval.** Production defaults to two web tasks, Multi-AZ PostgreSQL and a two-node Redis replication group. The ALB, WAF, NAT, RDS, Redis, Fargate, S3, CloudFront, ECR, Secrets Manager and CloudWatch are billable. Review the AWS Pricing Calculator and approve the monthly spend before the first apply.
6. **Egress and provider choices.** The default AI provider is deterministic demo mode and makes no external model calls. OpenAI mode needs an `OPENAI_API_KEY` secret and a separate privacy/data-processing review. External draft processing remains disabled by default; set the operator flag only after that review.

## GitHub configuration

Create GitHub Environments named **staging** and **production**. Protect production with required reviewers/approval, and scope each environment to the appropriate deployment branch or release policy.

Add these **environment variables** to each environment:

| Variable | Value |
|---|---|
| `AWS_REGION` | Target AWS region (default `ap-south-1`) |
| `TF_STATE_BUCKET` | Pre-created, versioned, encrypted S3 state bucket |
| `EDITION_VPC_ID` | Existing VPC ID |
| `EDITION_PUBLIC_SUBNET_IDS` | JSON array of at least two public subnet IDs |
| `EDITION_PRIVATE_SUBNET_IDS` | JSON array of at least two private subnet IDs |
| `EDITION_DOMAIN_NAME` | DNS hostname, e.g. `edition.example.com` (hostname only, no scheme) |
| `EDITION_CERTIFICATE_ARN` | ACM certificate ARN in `AWS_REGION` |
| `EDITION_ROUTE53_ZONE_ID` | Optional Route 53 hosted zone ID |
| `EDITION_AI_PROVIDER` | `demo` by default; `openai` only after approval |
| `EDITION_AI_EXTERNAL_PROCESSING_ENABLED` | `false` until privacy/legal review has been completed |
| `EDITION_ALARM_EMAIL` | Optional SNS alarm destination email; confirm the subscription |

Add these **environment secrets**:

- `AWS_DEPLOY_ROLE_ARN` — IAM role ARN trusted by GitHub OIDC for this repository and the selected environment.
- `OPENAI_API_KEY` — only when `EDITION_AI_PROVIDER=openai`.

### GitHub OIDC trust policy

Create the IAM OIDC identity provider for `https://token.actions.githubusercontent.com` with audience `sts.amazonaws.com`. This repository was created after GitHub's 15 July 2026 subject-claim change; use the repository and owner IDs in the trust-policy subject. Scope the role to these two environment subjects (do not use a wildcard subject):

- `repo:sharanyasharma8@148067297/edition-editorial-platform@1454147692:environment:staging`
- `repo:sharanyasharma8@148067297/edition-editorial-platform@1454147692:environment:production`

The trust policy must also require `token.actions.githubusercontent.com:aud = sts.amazonaws.com`. Grant the role only the permissions needed to manage this stack and push ECR images: ECS, ECR, EC2 security groups/network reads, ELBv2, RDS, ElastiCache, S3, CloudFront, Secrets Manager, IAM role/policy creation and PassRole, CloudWatch Logs/Events/Alarms, optional Route 53 and SNS, plus access to the state bucket. Restrict state access to the two environment-specific keys under `edition/`; scope `iam:PassRole` to the ECS task roles created for EDITION. Review the resulting policy with your AWS administrator before use.

The workflow uses `aws-actions/configure-aws-credentials` with OIDC and temporary credentials; no access key ID or secret access key is required.

## Deploy

1. Confirm the domain resolves to the intended ALB target after the workflow creates the load balancer. The ACM certificate must already be issued and valid.
2. Confirm the private subnets have the outbound paths described above and can reach ECR, S3, Secrets Manager, CloudWatch Logs and the public application hostname.
3. Check the Terraform example inputs in [infra/aws/terraform/terraform.tfvars.example](../infra/aws/terraform/terraform.tfvars.example). The GitHub workflow supplies these values from the protected environment.
4. Open **Actions → Deploy EDITION to AWS → Run workflow** and choose `staging` first. The workflow initializes the remote state with native locking, validates Terraform, bootstraps the infrastructure at zero web tasks, builds/pushes commit-SHA-tagged immutable images, runs migrations and the initial account seed in a one-off task, then starts the web service.
5. Validate the staging site, sign-in, two brands, CMS roles, image upload/CDN delivery, AI demo response, private draft preview, scheduled publishing, database persistence, backups, logs and alarms.
6. Only after staging validation, dispatch the same workflow for **production** and approve it through the protected GitHub Environment. Production targets two web tasks, Multi-AZ PostgreSQL and two Redis nodes.
7. Confirm the SNS email subscription if alarm notifications were configured.

The deployment summary records the commit, environment, URL and image tags. The workflow never prints initial password values. The seed is repeatable and preserves existing account passwords so that normal releases cannot silently undo an operator's credential rotation.

## Initial CMS credentials and rotation

Terraform generates unique initial editor/author passwords and stores them in AWS Secrets Manager. The Terraform outputs expose only the secret ARNs, not the secret values. Retrieve each value through the AWS console or a trusted operator session, for example:

```bash
aws secretsmanager get-secret-value \
  --secret-id <editor-initial-password-secret-arn> \
  --query SecretString --output text

aws secretsmanager get-secret-value \
  --secret-id <author-initial-password-secret-arn> \
  --query SecretString --output text
```

Deliver credentials privately. Do not paste them into GitHub logs, issues, PR comments or source control. The seed uses these Secrets Manager values only when the corresponding account is first created; repeat deployments do not overwrite an existing password. The CMS currently has no self-service password-reset/MFA workflow. For a later password rotation, use a controlled database-admin procedure to write a new scrypt hash and update the corresponding secret at the same time; do not expect a routine deployment to reset an existing account. Verify sign-in and retire the old credential.

## Operational boundaries

- RDS automated backups are enabled and production deletion protection is on. Test restore and rollback procedures before public launch; a configured backup is not proof of a successful restore.
- S3 media objects are private, encrypted, versioned and delivered through CloudFront OAC. Keep the bucket policy restricted to the distribution origin.
- Redis is a cache/rate-limit store, not the system of record. PostgreSQL is the durable content store.
- The scheduler task invokes the protected application endpoint through the configured HTTPS hostname. Its private subnets therefore need the outbound path documented above; check EventBridge task failures and CloudWatch logs.
- Do not enable `ENABLE_DEMO_AUTH` or local JSON storage in production. The stack sets `EDITION_USE_DB=true`, uses DB-backed scrypt credentials and enforces HTTPS cookies.
- External AI processing is disabled by default and additionally requires authorized editor/admin role plus per-request consent. Deterministic demo output remains available without sending unpublished material to an external provider.
- The stack does not include a WAF, formal penetration test, WCAG conformance report, external privacy/legal approval or disaster-recovery exercise. Complete those reviews before treating the deployment as production-certified.
- No AWS account, network, state bucket, certificate, domain, DNS record, billable resource or public live URL has been provisioned by this repository change.
