locals {
  prefix = "${var.name}-${var.environment}"
  tags = {
    Project     = "EDITION"
    Environment = var.environment
  }

  database_url = "postgresql://edition:${urlencode(random_password.database.result)}@${aws_db_instance.postgres.address}:5432/edition?schema=public&sslmode=require"
  redis_url    = "rediss://:${random_password.redis.result}@${aws_elasticache_replication_group.redis.primary_endpoint_address}:${aws_elasticache_replication_group.redis.port}/0"

  web_environment = [
    { name = "NODE_ENV", value = "production" },
    { name = "NEXT_PUBLIC_SITE_URL", value = "https://${var.domain_name}" },
    { name = "COOKIE_SECURE", value = "true" },
    { name = "EDITION_USE_DB", value = "true" },
    { name = "AWS_REGION", value = var.aws_region },
    { name = "AI_SERVICE_URL", value = "http://127.0.0.1:8001" },
    { name = "AI_PROVIDER", value = lower(var.ai_provider) },
    { name = "AI_EXTERNAL_PROCESSING_ENABLED", value = tostring(var.ai_external_processing_enabled) },
    { name = "OPENAI_MODEL", value = var.openai_model },
    { name = "OPENAI_EMBEDDING_MODEL", value = var.openai_embedding_model },
    { name = "S3_MEDIA_BUCKET", value = aws_s3_bucket.media.bucket },
    { name = "MEDIA_BASE_URL", value = "https://${aws_cloudfront_distribution.media.domain_name}" }
  ]

  web_secrets = [
    { name = "DATABASE_URL", valueFrom = aws_secretsmanager_secret.database_url.arn },
    { name = "REDIS_URL", valueFrom = aws_secretsmanager_secret.redis_url.arn },
    { name = "SESSION_SECRET", valueFrom = aws_secretsmanager_secret.session_secret.arn },
    { name = "AI_SERVICE_TOKEN", valueFrom = aws_secretsmanager_secret.ai_service_token.arn },
    { name = "CRON_SECRET", valueFrom = aws_secretsmanager_secret.cron_secret.arn }
  ]

  release_environment = [
    { name = "NODE_ENV", value = "production" },
    { name = "EDITION_USE_DB", value = "true" },
    { name = "AWS_REGION", value = var.aws_region }
  ]

  release_secrets = [
    { name = "DATABASE_URL", valueFrom = aws_secretsmanager_secret.database_url.arn },
    { name = "DEMO_EDITOR_PASSWORD", valueFrom = aws_secretsmanager_secret.editor_password.arn },
    { name = "DEMO_AUTHOR_PASSWORD", valueFrom = aws_secretsmanager_secret.author_password.arn }
  ]

  scheduler_secrets = [
    { name = "DATABASE_URL", valueFrom = aws_secretsmanager_secret.database_url.arn },
    { name = "CRON_SECRET", valueFrom = aws_secretsmanager_secret.cron_secret.arn }
  ]
}

data "aws_caller_identity" "current" {}

resource "random_password" "database" {
  length  = 36
  special = false
}

resource "random_password" "redis" {
  length  = 40
  special = false
}

resource "random_password" "session" {
  length  = 64
  special = false
}

resource "random_password" "cron" {
  length  = 48
  special = false
}

resource "random_password" "ai_token" {
  length  = 48
  special = false
}

resource "random_password" "editor" {
  length  = 32
  special = false
}

resource "random_password" "author" {
  length  = 32
  special = false
}

resource "random_id" "snapshot" {
  byte_length = 4
}

resource "aws_secretsmanager_secret" "database_url" {
  name                    = "${local.prefix}/database-url"
  recovery_window_in_days = 7
}

resource "aws_secretsmanager_secret_version" "database_url" {
  secret_id     = aws_secretsmanager_secret.database_url.id
  secret_string = local.database_url
}

resource "aws_secretsmanager_secret" "redis_url" {
  name                    = "${local.prefix}/redis-url"
  recovery_window_in_days = 7
}

resource "aws_secretsmanager_secret_version" "redis_url" {
  secret_id     = aws_secretsmanager_secret.redis_url.id
  secret_string = local.redis_url
}

resource "aws_secretsmanager_secret" "session_secret" {
  name                    = "${local.prefix}/session-secret"
  recovery_window_in_days = 7
}

resource "aws_secretsmanager_secret_version" "session_secret" {
  secret_id     = aws_secretsmanager_secret.session_secret.id
  secret_string = random_password.session.result
}

resource "aws_secretsmanager_secret" "cron_secret" {
  name                    = "${local.prefix}/cron-secret"
  recovery_window_in_days = 7
}

resource "aws_secretsmanager_secret_version" "cron_secret" {
  secret_id     = aws_secretsmanager_secret.cron_secret.id
  secret_string = random_password.cron.result
}

resource "aws_secretsmanager_secret" "ai_service_token" {
  name                    = "${local.prefix}/ai-service-token"
  recovery_window_in_days = 7
}

resource "aws_secretsmanager_secret_version" "ai_service_token" {
  secret_id     = aws_secretsmanager_secret.ai_service_token.id
  secret_string = random_password.ai_token.result
}

resource "aws_secretsmanager_secret" "editor_password" {
  name                    = "${local.prefix}/editor-initial-password"
  recovery_window_in_days = 7
}

resource "aws_secretsmanager_secret_version" "editor_password" {
  secret_id     = aws_secretsmanager_secret.editor_password.id
  secret_string = random_password.editor.result
}

resource "aws_secretsmanager_secret" "author_password" {
  name                    = "${local.prefix}/author-initial-password"
  recovery_window_in_days = 7
}

resource "aws_secretsmanager_secret_version" "author_password" {
  secret_id     = aws_secretsmanager_secret.author_password.id
  secret_string = random_password.author.result
}

resource "aws_secretsmanager_secret" "openai_api_key" {
  count                   = lower(var.ai_provider) == "openai" ? 1 : 0
  name                    = "${local.prefix}/openai-api-key"
  recovery_window_in_days = 7
}

resource "aws_secretsmanager_secret_version" "openai_api_key" {
  count         = lower(var.ai_provider) == "openai" ? 1 : 0
  secret_id     = aws_secretsmanager_secret.openai_api_key[0].id
  secret_string = var.openai_api_key

  lifecycle {
    precondition {
      condition     = var.openai_api_key != null && trimspace(var.openai_api_key) != ""
      error_message = "Set the protected OPENAI_API_KEY GitHub Environment secret when ai_provider is openai."
    }
  }
}

resource "aws_db_subnet_group" "postgres" {
  name       = "${local.prefix}-postgres"
  subnet_ids = var.private_subnet_ids
  tags       = local.tags
}

resource "aws_security_group" "alb" {
  name        = "${local.prefix}-alb"
  description = "Public HTTPS entry to EDITION."
  vpc_id      = var.vpc_id

  ingress {
    description = "HTTP redirect to HTTPS"
    from_port   = 80
    to_port     = 80
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  ingress {
    description = "Public HTTPS"
    from_port   = 443
    to_port     = 443
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = local.tags
}

resource "aws_security_group" "application" {
  name        = "${local.prefix}-application"
  description = "Private ECS tasks. Web traffic is accepted only from the ALB."
  vpc_id      = var.vpc_id

  ingress {
    description     = "Next.js web container from the ALB"
    from_port       = 3000
    to_port         = 3000
    protocol        = "tcp"
    security_groups = [aws_security_group.alb.id]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = local.tags
}

resource "aws_security_group" "postgres" {
  name        = "${local.prefix}-postgres"
  description = "PostgreSQL ingress from EDITION ECS tasks only."
  vpc_id      = var.vpc_id

  ingress {
    from_port       = 5432
    to_port         = 5432
    protocol        = "tcp"
    security_groups = [aws_security_group.application.id]
  }

  tags = local.tags
}

resource "aws_security_group" "redis" {
  name        = "${local.prefix}-redis"
  description = "Redis TLS ingress from EDITION ECS tasks only."
  vpc_id      = var.vpc_id

  ingress {
    from_port       = 6379
    to_port         = 6379
    protocol        = "tcp"
    security_groups = [aws_security_group.application.id]
  }

  tags = local.tags
}

resource "aws_db_instance" "postgres" {
  identifier                   = "${local.prefix}-postgres"
  engine                       = "postgres"
  multi_az                     = var.environment == "production"
  instance_class               = var.db_instance_class
  allocated_storage            = 20
  max_allocated_storage        = 100
  storage_type                 = "gp3"
  storage_encrypted            = true
  db_name                      = "edition"
  username                     = "edition"
  password                     = random_password.database.result
  port                         = 5432
  db_subnet_group_name         = aws_db_subnet_group.postgres.name
  vpc_security_group_ids       = [aws_security_group.postgres.id]
  publicly_accessible          = false
  backup_retention_period      = var.backup_retention_days
  deletion_protection          = var.environment == "production"
  skip_final_snapshot          = false
  final_snapshot_identifier    = "${local.prefix}-final-${random_id.snapshot.hex}"
  copy_tags_to_snapshot        = true
  auto_minor_version_upgrade   = true
  performance_insights_enabled = true
  apply_immediately            = var.environment == "staging"

  tags = local.tags
}

resource "aws_elasticache_subnet_group" "redis" {
  name       = "${local.prefix}-redis"
  subnet_ids = var.private_subnet_ids
}

resource "aws_elasticache_replication_group" "redis" {
  replication_group_id       = "${local.prefix}-redis"
  description                = "Private encrypted EDITION cache and rate limiter."
  engine                     = "redis"
  engine_version             = "7.1"
  node_type                  = var.redis_node_type
  num_cache_clusters         = var.environment == "production" ? 2 : 1
  port                       = 6379
  parameter_group_name       = "default.redis7"
  subnet_group_name          = aws_elasticache_subnet_group.redis.name
  security_group_ids         = [aws_security_group.redis.id]
  at_rest_encryption_enabled = true
  transit_encryption_enabled = true
  auth_token                 = random_password.redis.result
  automatic_failover_enabled = var.environment == "production"
  multi_az_enabled           = var.environment == "production"
  apply_immediately          = var.environment == "staging"

  tags = local.tags
}

resource "aws_ecr_repository" "web" {
  name                 = "${local.prefix}-web"
  image_tag_mutability = "IMMUTABLE"
  image_scanning_configuration {
    scan_on_push = true
  }
  encryption_configuration {
    encryption_type = "AES256"
  }
}

resource "aws_ecr_repository" "ai" {
  name                 = "${local.prefix}-ai"
  image_tag_mutability = "IMMUTABLE"
  image_scanning_configuration {
    scan_on_push = true
  }
  encryption_configuration {
    encryption_type = "AES256"
  }
}

resource "aws_ecr_lifecycle_policy" "web" {
  repository = aws_ecr_repository.web.name
  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Retain the 20 most recent immutable release images."
      selection = {
        tagStatus      = "tagged"
        tagPatternList = ["*"]
        countType      = "imageCountMoreThan"
        countNumber    = 20
      }
      action = { type = "expire" }
    }]
  })
}

resource "aws_ecr_lifecycle_policy" "ai" {
  repository = aws_ecr_repository.ai.name
  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Retain the 20 most recent immutable release images."
      selection = {
        tagStatus      = "tagged"
        tagPatternList = ["*"]
        countType      = "imageCountMoreThan"
        countNumber    = 20
      }
      action = { type = "expire" }
    }]
  })
}

resource "aws_s3_bucket" "media" {
  bucket_prefix = "${local.prefix}-media-${data.aws_caller_identity.current.account_id}-"
  force_destroy = false
}

resource "aws_s3_bucket_public_access_block" "media" {
  bucket                  = aws_s3_bucket.media.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_versioning" "media" {
  bucket = aws_s3_bucket.media.id
  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "media" {
  bucket = aws_s3_bucket.media.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_lifecycle_configuration" "media" {
  bucket = aws_s3_bucket.media.id

  rule {
    id     = "expire-noncurrent-media-versions"
    status = "Enabled"

    filter {
      prefix = "editorial/"
    }

    noncurrent_version_expiration {
      noncurrent_days = 90
    }
  }
}

resource "aws_cloudfront_origin_access_control" "media" {
  name                              = "${local.prefix}-media-oac"
  description                       = "Private EDITION media origin."
  origin_access_control_origin_type = "s3"
  signing_behavior                  = "always"
  signing_protocol                  = "sigv4"
}

resource "aws_cloudfront_distribution" "media" {
  enabled         = true
  comment         = "${local.prefix} editorial media CDN"
  price_class     = "PriceClass_100"
  is_ipv6_enabled = true

  origin {
    domain_name              = aws_s3_bucket.media.bucket_regional_domain_name
    origin_id                = "edition-media-s3"
    origin_access_control_id = aws_cloudfront_origin_access_control.media.id
  }

  default_cache_behavior {
    target_origin_id       = "edition-media-s3"
    viewer_protocol_policy = "redirect-to-https"
    allowed_methods        = ["GET", "HEAD", "OPTIONS"]
    cached_methods         = ["GET", "HEAD", "OPTIONS"]
    compress               = true

    forwarded_values {
      query_string = false
      cookies {
        forward = "none"
      }
    }
  }

  restrictions {
    geo_restriction {
      restriction_type = "none"
    }
  }

  viewer_certificate {
    cloudfront_default_certificate = true
  }

  depends_on = [
    aws_s3_bucket_public_access_block.media,
    aws_s3_bucket_server_side_encryption_configuration.media,
    aws_s3_bucket_versioning.media
  ]

  tags = local.tags
}

resource "aws_s3_bucket_policy" "media" {
  bucket = aws_s3_bucket.media.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Sid       = "AllowCloudFrontReadOnly"
      Effect    = "Allow"
      Principal = { Service = "cloudfront.amazonaws.com" }
      Action    = ["s3:GetObject"]
      Resource  = "${aws_s3_bucket.media.arn}/editorial/*"
      Condition = {
        StringEquals = {
          "AWS:SourceArn" = aws_cloudfront_distribution.media.arn
        }
      }
    }]
  })
  depends_on = [aws_s3_bucket_public_access_block.media]
}

resource "aws_cloudwatch_log_group" "web" {
  name              = "/ecs/${local.prefix}/web"
  retention_in_days = 30
}

resource "aws_cloudwatch_log_group" "ai" {
  name              = "/ecs/${local.prefix}/ai"
  retention_in_days = 30
}

resource "aws_iam_role" "execution" {
  name = "${local.prefix}-ecs-execution"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "ecs-tasks.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}

resource "aws_iam_role_policy_attachment" "execution" {
  role       = aws_iam_role.execution.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

resource "aws_iam_role_policy" "execution_secrets" {
  name = "read-edition-runtime-secrets"
  role = aws_iam_role.execution.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect = "Allow"
      Action = ["secretsmanager:GetSecretValue"]
      Resource = concat([
        aws_secretsmanager_secret.database_url.arn,
        aws_secretsmanager_secret.redis_url.arn,
        aws_secretsmanager_secret.session_secret.arn,
        aws_secretsmanager_secret.cron_secret.arn,
        aws_secretsmanager_secret.ai_service_token.arn,
        aws_secretsmanager_secret.editor_password.arn,
        aws_secretsmanager_secret.author_password.arn
      ], var.ai_provider == "openai" ? [aws_secretsmanager_secret.openai_api_key[0].arn] : [])
    }]
  })
}

resource "aws_iam_role" "task" {
  name = "${local.prefix}-ecs-task"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "ecs-tasks.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}

resource "aws_iam_role_policy" "task_media" {
  name = "write-edition-media"
  role = aws_iam_role.task.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["s3:PutObject", "s3:DeleteObject"]
      Resource = "${aws_s3_bucket.media.arn}/editorial/*"
    }]
  })
}

resource "aws_ecs_cluster" "this" {
  name = local.prefix
  setting {
    name  = "containerInsights"
    value = "enabled"
  }
  tags = local.tags
}

resource "aws_wafv2_web_acl" "app" {
  count = var.enable_waf ? 1 : 0

  name  = "${local.prefix}-web-acl"
  scope = "REGIONAL"

  default_action {
    allow {}
  }

  rule {
    name     = "AWSManagedCommon"
    priority = 0

    override_action {
      none {}
    }

    statement {
      managed_rule_group_statement {
        name        = "AWSManagedRulesCommonRuleSet"
        vendor_name = "AWS"

        # Multipart image uploads are limited to 5 MiB and validated by the application.
        # Count (rather than block) this managed rule because WAF's body inspection
        # window is smaller than valid editorial image uploads.
        rule_action_override {
          name = "SizeRestrictions_BODY"
          action_to_use {
            count {}
          }
        }
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.prefix}-common"
      sampled_requests_enabled   = true
    }
  }

  rule {
    name     = "AWSManagedKnownBadInputs"
    priority = 1

    override_action {
      none {}
    }

    statement {
      managed_rule_group_statement {
        name        = "AWSManagedRulesKnownBadInputsRuleSet"
        vendor_name = "AWS"
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.prefix}-known-bad-inputs"
      sampled_requests_enabled   = true
    }
  }

  rule {
    name     = "AWSManagedSQLi"
    priority = 2

    override_action {
      none {}
    }

    statement {
      managed_rule_group_statement {
        name        = "AWSManagedRulesSQLiRuleSet"
        vendor_name = "AWS"
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.prefix}-sqli"
      sampled_requests_enabled   = true
    }
  }

  rule {
    name     = "IPRateLimit"
    priority = 3

    action {
      block {}
    }

    statement {
      rate_based_statement {
        limit              = 2000
        aggregate_key_type = "IP"
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.prefix}-rate-limit"
      sampled_requests_enabled   = true
    }
  }

  visibility_config {
    cloudwatch_metrics_enabled = true
    metric_name                = "${local.prefix}-web-acl"
    sampled_requests_enabled   = true
  }

  tags = local.tags
}

resource "aws_wafv2_web_acl_association" "app" {
  count        = var.enable_waf ? 1 : 0
  resource_arn = aws_lb.app.arn
  web_acl_arn  = aws_wafv2_web_acl.app[0].arn
}
resource "aws_lb" "app" {
  name                       = "${var.name}-${var.environment}"
  internal                   = false
  load_balancer_type         = "application"
  security_groups            = [aws_security_group.alb.id]
  subnets                    = var.public_subnet_ids
  enable_deletion_protection = var.environment == "production"
  drop_invalid_header_fields = true
  tags                       = local.tags
}

resource "aws_lb_target_group" "web" {
  name        = "${var.name}-${var.environment}-web"
  port        = 3000
  protocol    = "HTTP"
  target_type = "ip"
  vpc_id      = var.vpc_id

  health_check {
    enabled             = true
    path                = "/api/health"
    protocol            = "HTTP"
    matcher             = "200"
    interval            = 30
    timeout             = 5
    healthy_threshold   = 3
    unhealthy_threshold = 3
  }

  tags = local.tags
}

resource "aws_lb_listener" "http" {
  load_balancer_arn = aws_lb.app.arn
  port              = 80
  protocol          = "HTTP"
  default_action {
    type = "redirect"
    redirect {
      port        = "443"
      protocol    = "HTTPS"
      status_code = "HTTP_301"
    }
  }
}

resource "aws_lb_listener" "https" {
  load_balancer_arn = aws_lb.app.arn
  port              = 443
  protocol          = "HTTPS"
  ssl_policy        = "ELBSecurityPolicy-TLS13-1-2-2021-06"
  certificate_arn   = var.certificate_arn

  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.web.arn
  }
}

locals {
  web_container = {
    name      = "web"
    image     = "${aws_ecr_repository.web.repository_url}:${var.web_image_tag}"
    essential = true
    cpu       = 768
    memory    = 1536

    portMappings = [{
      containerPort = 3000
      hostPort      = 3000
      protocol      = "tcp"
    }]

    environment = local.web_environment
    secrets     = local.web_secrets

    healthCheck = {
      command     = ["CMD", "node", "-e", "fetch('http://127.0.0.1:3000/api/health').then(r=>process.exit(r.ok?0:1)).catch(()=>process.exit(1))"]
      interval    = 30
      timeout     = 5
      retries     = 3
      startPeriod = 120
    }

    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.web.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "web"
      }
    }
  }

  ai_container = {
    name      = "ai"
    image     = "${aws_ecr_repository.ai.repository_url}:${var.ai_image_tag}"
    essential = true
    cpu       = 256
    memory    = 512

    environment = [
      { name = "NODE_ENV", value = "production" },
      { name = "AI_PROVIDER", value = lower(var.ai_provider) },
      { name = "AI_EXTERNAL_PROCESSING_ENABLED", value = tostring(var.ai_external_processing_enabled) },
      { name = "OPENAI_MODEL", value = var.openai_model },
      { name = "OPENAI_EMBEDDING_MODEL", value = var.openai_embedding_model }
    ]

    secrets = concat(
      [{ name = "AI_SERVICE_TOKEN", valueFrom = aws_secretsmanager_secret.ai_service_token.arn }],
      var.ai_provider == "openai" ? [{ name = "OPENAI_API_KEY", valueFrom = aws_secretsmanager_secret.openai_api_key[0].arn }] : []
    )

    healthCheck = {
      command     = ["CMD", "python", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8001/v1/health', timeout=3)"]
      interval    = 30
      timeout     = 5
      retries     = 3
      startPeriod = 30
    }

    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.ai.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "ai"
      }
    }
  }
}

resource "aws_ecs_task_definition" "application" {
  family                   = "${local.prefix}-application"
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  cpu                      = "1024"
  memory                   = "2048"
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.task.arn
  container_definitions    = jsonencode([local.web_container, local.ai_container])
  depends_on = [
    aws_iam_role_policy_attachment.execution,
    aws_iam_role_policy.execution_secrets,
    aws_iam_role_policy.task_media,
    aws_cloudwatch_log_group.web,
    aws_cloudwatch_log_group.ai
  ]
  tags = local.tags
}

resource "aws_ecs_task_definition" "release" {
  family                   = "${local.prefix}-release"
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  cpu                      = "1024"
  memory                   = "2048"
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.task.arn

  container_definitions = jsonencode([{
    name        = "web"
    image       = "${aws_ecr_repository.web.repository_url}:${var.web_image_tag}"
    essential   = true
    cpu         = 1024
    memory      = 2048
    command     = ["sh", "-c", "./node_modules/.bin/prisma migrate deploy && ./node_modules/.bin/tsx prisma/seed.ts"]
    environment = local.release_environment
    secrets     = local.release_secrets
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.web.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "release"
      }
    }
  }])

  depends_on = [
    aws_iam_role_policy_attachment.execution,
    aws_iam_role_policy.execution_secrets,
    aws_cloudwatch_log_group.web,
    aws_db_instance.postgres,
    aws_elasticache_replication_group.redis,
    aws_secretsmanager_secret_version.database_url,
    aws_secretsmanager_secret_version.redis_url,
    aws_secretsmanager_secret_version.editor_password,
    aws_secretsmanager_secret_version.author_password
  ]
  tags = local.tags
}

resource "aws_ecs_task_definition" "scheduler" {
  family                   = "${local.prefix}-scheduler"
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  cpu                      = "512"
  memory                   = "1024"
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.task.arn

  container_definitions = jsonencode([{
    name      = "web"
    image     = "${aws_ecr_repository.web.repository_url}:${var.web_image_tag}"
    essential = true
    cpu       = 512
    memory    = 1024
    environment = concat(local.release_environment, [
      { name = "NEXT_PUBLIC_SITE_URL", value = "https://${var.domain_name}" }
    ])
    secrets     = local.scheduler_secrets
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        "awslogs-group"         = aws_cloudwatch_log_group.web.name
        "awslogs-region"        = var.aws_region
        "awslogs-stream-prefix" = "scheduled-publisher"
      }
    }
  }])

  depends_on = [
    aws_iam_role_policy_attachment.execution,
    aws_iam_role_policy.execution_secrets,
    aws_cloudwatch_log_group.web,
    aws_db_instance.postgres,
    aws_elasticache_replication_group.redis,
    aws_secretsmanager_secret_version.database_url,
    aws_secretsmanager_secret_version.redis_url,
    aws_secretsmanager_secret_version.cron_secret,
    aws_secretsmanager_secret_version.editor_password,
    aws_secretsmanager_secret_version.author_password
  ]
  tags = local.tags
}

resource "aws_ecs_service" "web" {
  name                               = "${local.prefix}-web"
  cluster                            = aws_ecs_cluster.this.id
  task_definition                    = aws_ecs_task_definition.application.arn
  desired_count                      = var.desired_count
  launch_type                        = "FARGATE"
  platform_version                   = "LATEST"
  health_check_grace_period_seconds  = 180
  deployment_minimum_healthy_percent = 100
  deployment_maximum_percent         = 200
  enable_execute_command             = false

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  network_configuration {
    subnets          = var.private_subnet_ids
    security_groups  = [aws_security_group.application.id]
    assign_public_ip = false
  }

  load_balancer {
    target_group_arn = aws_lb_target_group.web.arn
    container_name   = "web"
    container_port   = 3000
  }

  depends_on = [
    aws_lb_listener.https,
    aws_lb_listener.http,
    aws_wafv2_web_acl_association.app,
    aws_db_instance.postgres,
    aws_elasticache_replication_group.redis,
    aws_secretsmanager_secret_version.database_url,
    aws_secretsmanager_secret_version.redis_url,
    aws_secretsmanager_secret_version.session_secret,
    aws_secretsmanager_secret_version.ai_service_token,
    aws_secretsmanager_secret_version.cron_secret
  ]
  tags = local.tags
}

resource "aws_cloudwatch_event_rule" "scheduled_publishing" {
  name                = "${local.prefix}-scheduled-publishing"
  description         = "Promote due EDITION stories every five minutes."
  schedule_expression = "rate(5 minutes)"
}

resource "aws_iam_role" "eventbridge_ecs" {
  name = "${local.prefix}-eventbridge-ecs"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "events.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}

resource "aws_iam_role_policy" "eventbridge_ecs" {
  name = "run-scheduled-publisher-task"
  role = aws_iam_role.eventbridge_ecs.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = ["ecs:RunTask"]
        Resource = aws_ecs_task_definition.scheduler.arn
        Condition = {
          ArnEquals = { "ecs:cluster" = aws_ecs_cluster.this.arn }
        }
      },
      {
        Effect   = "Allow"
        Action   = ["iam:PassRole"]
        Resource = [aws_iam_role.execution.arn, aws_iam_role.task.arn]
        Condition = {
          StringLike = { "iam:PassedToService" = "ecs-tasks.amazonaws.com" }
        }
      }
    ]
  })
}

resource "aws_cloudwatch_event_target" "scheduled_publishing" {
  count = var.enable_scheduler ? 1 : 0

  rule      = aws_cloudwatch_event_rule.scheduled_publishing.name
  target_id = "edition-scheduled-publisher"
  arn       = aws_ecs_cluster.this.arn
  role_arn  = aws_iam_role.eventbridge_ecs.arn

  ecs_target {
    task_count          = 1
    launch_type         = "FARGATE"
    platform_version    = "LATEST"
    task_definition_arn = aws_ecs_task_definition.scheduler.arn

    network_configuration {
      subnets          = var.private_subnet_ids
      security_groups  = [aws_security_group.application.id]
      assign_public_ip = false
    }
  }

  input = jsonencode({
    containerOverrides = [{
      name = "web"
      command = [
        "node", "-e",
        "fetch(process.env.NEXT_PUBLIC_SITE_URL + '/api/internal/publish-scheduled', {method:'POST',headers:{authorization:'Bearer '+process.env.CRON_SECRET}}).then(async r=>{const body=await r.text();console.log(body);if(!r.ok)process.exit(1)}).catch(e=>{console.error(e);process.exit(1)})"
      ]
    }]
  })

  depends_on = [
    aws_iam_role_policy.eventbridge_ecs,
    aws_ecs_service.web,
    aws_secretsmanager_secret_version.cron_secret
  ]
}

resource "aws_cloudwatch_metric_alarm" "alb_5xx" {
  alarm_name          = "${local.prefix}-alb-5xx"
  alarm_description   = "ALB is returning repeated 5xx responses."
  namespace           = "AWS/ApplicationELB"
  metric_name         = "HTTPCode_ELB_5XX_Count"
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 2
  threshold           = 5
  comparison_operator = "GreaterThanOrEqualToThreshold"
  dimensions = {
    LoadBalancer = aws_lb.app.arn_suffix
  }
  alarm_actions = var.alarm_email == null ? [] : [aws_sns_topic.alerts[0].arn]
  tags          = local.tags
}

resource "aws_cloudwatch_metric_alarm" "rds_cpu" {
  alarm_name          = "${local.prefix}-rds-cpu"
  alarm_description   = "RDS CPU utilisation is above 80 percent."
  namespace           = "AWS/RDS"
  metric_name         = "CPUUtilization"
  statistic           = "Average"
  period              = 300
  evaluation_periods  = 2
  threshold           = 80
  comparison_operator = "GreaterThanThreshold"
  dimensions = {
    DBInstanceIdentifier = aws_db_instance.postgres.identifier
  }
  alarm_actions = var.alarm_email == null ? [] : [aws_sns_topic.alerts[0].arn]
  tags          = local.tags
}

resource "aws_cloudwatch_metric_alarm" "ecs_cpu" {
  alarm_name          = "${local.prefix}-ecs-cpu"
  alarm_description   = "ECS web service average CPU utilisation is above 80 percent."
  namespace           = "AWS/ECS"
  metric_name         = "CPUUtilization"
  statistic           = "Average"
  period              = 300
  evaluation_periods  = 2
  threshold           = 80
  comparison_operator = "GreaterThanThreshold"
  dimensions = {
    ClusterName = aws_ecs_cluster.this.name
    ServiceName = aws_ecs_service.web.name
  }
  alarm_actions = var.alarm_email == null ? [] : [aws_sns_topic.alerts[0].arn]
  tags          = local.tags
}

resource "aws_sns_topic" "alerts" {
  count = var.alarm_email == null ? 0 : 1
  name  = "${local.prefix}-alerts"
}

resource "aws_sns_topic_subscription" "email" {
  count     = var.alarm_email == null ? 0 : 1
  topic_arn = aws_sns_topic.alerts[0].arn
  protocol  = "email"
  endpoint  = var.alarm_email
}

resource "aws_route53_record" "app" {
  count   = var.route53_zone_id == "" ? 0 : 1
  zone_id = var.route53_zone_id
  name    = var.domain_name
  type    = "A"

  alias {
    name                   = aws_lb.app.dns_name
    zone_id                = aws_lb.app.zone_id
    evaluate_target_health = true
  }
}