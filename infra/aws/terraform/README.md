# EDITION AWS infrastructure

This directory contains the Terraform stack used by the manual GitHub Actions deployment workflow.

## What it creates

- Public Application Load Balancer with HTTP-to-HTTPS redirect, ACM certificate on 443, AWS managed WAF protections and IP-based rate limiting.
- Private ECS Fargate service running Next.js and the FastAPI AI sidecar in one task.
- A separate ECS release task definition for database migrations and idempotent seed.
- EventBridge scheduled ECS task that invokes the protected scheduled-publishing endpoint every five minutes.
- Encrypted, private RDS PostgreSQL; production uses a Multi-AZ DB instance.
- Encrypted, TLS/authenticated ElastiCache Redis; production uses a two-node replication group with automatic failover.
- Private, versioned S3 media bucket with CloudFront Origin Access Control.
- Immutable, scan-on-push ECR repositories, CloudWatch logs/alarms and Secrets Manager credentials.

The stack deliberately does not create a VPC, NAT gateways, ACM certificate, DNS zone or Terraform state bucket. Those are account/network inputs and must be reviewed before applying.

## State and safety

Use a pre-created S3 state bucket with versioning, server-side encryption and a policy restricted to the GitHub deployment role. Terraform 1.10+ uses the S3 native lock file (use_lockfile = true); do not disable state locking. Never commit .tfstate, plan files, provider credentials or secret values.

The first deployment bootstraps resources and ECR repositories with desired_count=0, pushes immutable images, runs migrations/seeding, and only then applies the desired service count. Subsequent deployments push the new images, run the release task, then roll the ECS service with its deployment circuit breaker enabled.

## Required networking

Supply at least two public subnets across distinct Availability Zones and at least two private subnets across distinct Availability Zones in the same VPC. Public subnets must route to an Internet Gateway. Private subnets must have NAT egress or suitable VPC endpoints for ECR API/DKR, S3, CloudWatch Logs and Secrets Manager. The scheduled publisher also calls the configured HTTPS application hostname, so its private subnet needs outbound connectivity to the public ALB hostname (typically NAT).

ECS, RDS and Redis are not assigned public IPs. PostgreSQL and Redis security groups accept ingress only from the ECS application security group. The FastAPI service is a sidecar and is not registered with the public ALB.

## Production defaults

Production uses two web tasks, a Multi-AZ PostgreSQL DB and a two-node Redis replication group. Staging can use a single task and single-node data services to reduce cost. Review the regional AWS pricing calculator before running the workflow; NAT, ALB, RDS, Redis, Fargate and CloudFront are billable resources.

The optional SNS alert subscription sends a confirmation email. Alarm notifications are not active until that email subscription is confirmed.

## Commands

From the repository root:

```bash
terraform -chdir=infra/aws/terraform fmt -check -recursive
terraform -chdir=infra/aws/terraform init -backend=false
terraform -chdir=infra/aws/terraform validate
```

For a manual deployment, configure the backend and variables described in docs/AWS_DEPLOYMENT.md and use the GitHub Actions workflow. Avoid running terraform apply from a laptop with a different or unreviewed state configuration.
