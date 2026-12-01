output "application_url" {
  description = "Canonical EDITION application URL."
  value       = "https://${var.domain_name}"
}

output "load_balancer_dns_name" {
  description = "ALB DNS name. Create or verify the domain DNS record before expecting HTTPS traffic."
  value       = aws_lb.app.dns_name
}

output "ecs_cluster_name" {
  description = "ECS cluster used by the application and one-off release tasks."
  value       = aws_ecs_cluster.this.name
}

output "release_task_definition_arn" {
  description = "One-off task definition used for Prisma migrations and idempotent seed."
  value       = aws_ecs_task_definition.release.arn
}

output "application_security_group_id" {
  description = "Security group for private ECS application tasks."
  value       = aws_security_group.application.id
}

output "web_repository_url" {
  description = "ECR repository URL for the Next.js image."
  value       = aws_ecr_repository.web.repository_url
}

output "ai_repository_url" {
  description = "ECR repository URL for the FastAPI sidecar."
  value       = aws_ecr_repository.ai.repository_url
}

output "media_bucket_name" {
  description = "Private S3 bucket for editorial uploads."
  value       = aws_s3_bucket.media.bucket
}

output "media_cdn_domain" {
  description = "CloudFront hostname used as MEDIA_BASE_URL."
  value       = aws_cloudfront_distribution.media.domain_name
}

output "editor_initial_password_secret_arn" {
  description = "Secrets Manager ARN containing the initial editor password. Retrieve privately and rotate after first login."
  value       = aws_secretsmanager_secret.editor_password.arn
}

output "author_initial_password_secret_arn" {
  description = "Secrets Manager ARN containing the initial author password. Retrieve privately and rotate after first login."
  value       = aws_secretsmanager_secret.author_password.arn
}

output "cron_secret_arn" {
  description = "Secrets Manager ARN for the protected scheduled-publishing endpoint token."
  value       = aws_secretsmanager_secret.cron_secret.arn
}

output "runtime_secret_arns" {
  description = "Runtime Secrets Manager ARNs. Values are intentionally never output."
  value = {
    database_url     = aws_secretsmanager_secret.database_url.arn
    redis_url        = aws_secretsmanager_secret.redis_url.arn
    session_secret   = aws_secretsmanager_secret.session_secret.arn
    ai_service_token = aws_secretsmanager_secret.ai_service_token.arn
  }
}

output "waf_enabled" {
  description = "Whether the AWS WAF Web ACL is associated with the public ALB."
  value       = var.enable_waf
}
