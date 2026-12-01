variable "name" {
  description = "Short resource prefix used for names and tags."
  type        = string
  default     = "edition"

  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{1,15}$", var.name))
    error_message = "name must be 2-16 lowercase letters, numbers or hyphens and start with a letter."
  }
}

variable "environment" {
  description = "Deployment environment."
  type        = string

  validation {
    condition     = contains(["staging", "production"], var.environment)
    error_message = "environment must be staging or production."
  }
}

variable "aws_region" {
  description = "AWS region for all regional resources and the ACM certificate."
  type        = string
  default     = "ap-south-1"
}

variable "vpc_id" {
  description = "Existing VPC ID. The stack does not create a VPC or NAT gateways."
  type        = string
}

variable "public_subnet_ids" {
  description = "At least two public subnet IDs in different Availability Zones for the internet-facing ALB."
  type        = list(string)

  validation {
    condition     = length(distinct(var.public_subnet_ids)) >= 2
    error_message = "Provide at least two distinct public subnets."
  }
}

variable "private_subnet_ids" {
  description = "At least two private subnet IDs in different Availability Zones for ECS, RDS and Redis."
  type        = list(string)

  validation {
    condition     = length(distinct(var.private_subnet_ids)) >= 2
    error_message = "Provide at least two distinct private subnets."
  }
}

variable "domain_name" {
  description = "DNS hostname used by EDITION, for example edition.example.com. Create DNS for the ALB before the first release."
  type        = string
}

variable "certificate_arn" {
  description = "ACM certificate ARN for domain_name in aws_region."
  type        = string
}

variable "route53_zone_id" {
  description = "Optional Route 53 hosted zone ID. When supplied, Terraform creates an A alias for domain_name."
  type        = string
  default     = ""
}

variable "web_image_tag" {
  description = "Immutable tag for the Next.js web image. The deployment workflow sets this to the Git commit SHA."
  type        = string
  default     = "bootstrap"
}

variable "ai_image_tag" {
  description = "Immutable tag for the FastAPI sidecar image. The deployment workflow sets this to the Git commit SHA."
  type        = string
  default     = "bootstrap"
}

variable "desired_count" {
  description = "Number of web tasks. Bootstrap apply uses 0 until the first image is pushed and database migrations complete."
  type        = number
  default     = 2

  validation {
    condition     = var.desired_count >= 0 && var.desired_count <= 4
    error_message = "desired_count must be between 0 and 4."
  }
}

variable "db_instance_class" {
  description = "RDS PostgreSQL instance class. Review current regional availability and cost before deployment."
  type        = string
  default     = "db.t4g.small"
}

variable "redis_node_type" {
  description = "ElastiCache Redis node class. Review current regional availability and cost before deployment."
  type        = string
  default     = "cache.t4g.micro"
}

variable "enable_waf" {
  description = "Attach AWS WAF managed protections and an IP rate limit to the public ALB."
  type        = bool
  default     = true
}

variable "enable_scheduler" {
  description = "Create the scheduled-publishing EventBridge target. Keep false during bootstrap until the web service is released."
  type        = bool
  default     = true
}

variable "backup_retention_days" {
  description = "Automated PostgreSQL backup retention."
  type        = number
  default     = 7

  validation {
    condition     = var.backup_retention_days >= 1 && var.backup_retention_days <= 35
    error_message = "backup_retention_days must be between 1 and 35."
  }
}

variable "ai_provider" {
  description = "AI service provider. demo is the safe default; openai requires openai_api_key."
  type        = string
  default     = "demo"

  validation {
    condition     = contains(["demo", "openai"], lower(var.ai_provider))
    error_message = "ai_provider must be demo or openai."
  }
}

variable "ai_external_processing_enabled" {
  description = "Operator gate for sending editorial draft material to an external AI provider. Keep false until privacy/legal approval."
  type        = bool
  default     = false
}

variable "openai_api_key" {
  description = "Optional OpenAI API key. Required only when ai_provider=openai. Store as a protected GitHub Environment secret."
  type        = string
  sensitive   = true
  default     = null
  nullable    = true
}

variable "openai_model" {
  description = "OpenAI text model used by the AI sidecar when explicitly enabled."
  type        = string
  default     = "gpt-4.1-mini"
}

variable "openai_embedding_model" {
  description = "OpenAI embedding model used by the AI sidecar when explicitly enabled."
  type        = string
  default     = "text-embedding-3-small"
}

variable "alarm_email" {
  description = "Optional SNS alarm email. A subscription confirmation is required before notifications are delivered."
  type        = string
  default     = null
  nullable    = true
}
