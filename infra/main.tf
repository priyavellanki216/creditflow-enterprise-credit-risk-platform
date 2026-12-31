variable "vpc_id" { type = string }
variable "private_subnets" { type = list(string) }
variable "alb_security_group" { type = string }
variable "target_group_arn" { type = string }
variable "backend_image" { type = string }
variable "gateway_image" { type = string }
variable "jwt_secret_arn" { type = string }
variable "internal_secret_arn" { type = string }
variable "runtime_password_arn" { type = string }
variable "runtime_user" { type = string }
variable "start" { default = false }

resource "aws_security_group" "task" {
  name_prefix = "creditflow-task"
  vpc_id      = var.vpc_id
  ingress {
    protocol        = "tcp"
    from_port       = 8088
    to_port         = 8088
    security_groups = [var.alb_security_group]
  }
}
resource "aws_security_group_rule" "https" {
  type              = "egress"
  security_group_id = aws_security_group.task.id
  protocol          = "tcp"
  from_port         = 443
  to_port           = 443
  cidr_blocks       = ["0.0.0.0/0"]
}
resource "aws_security_group" "data" {
  name_prefix = "creditflow-data"
  vpc_id      = var.vpc_id
  dynamic "ingress" {
    for_each = toset(["5432", "6379"])
    content {
      protocol        = "tcp"
      from_port       = tonumber(ingress.value)
      to_port         = tonumber(ingress.value)
      security_groups = [aws_security_group.task.id]
    }
  }
}
resource "aws_security_group_rule" "out" {
  for_each                 = toset(["5432", "6379"])
  security_group_id        = aws_security_group.task.id
  type                     = "egress"
  from_port                = tonumber(each.value)
  to_port                  = tonumber(each.value)
  protocol                 = "tcp"
  source_security_group_id = aws_security_group.data.id
}
resource "aws_db_subnet_group" "db" { subnet_ids = var.private_subnets }
resource "aws_db_instance" "db" {
  identifier_prefix           = "creditflow-"
  db_name                     = "credit"
  engine                      = "postgres"
  engine_version              = "17"
  instance_class              = "db.t4g.micro"
  allocated_storage           = 20
  storage_encrypted           = true
  manage_master_user_password = true
  username                    = "cfowner"
  db_subnet_group_name        = aws_db_subnet_group.db.name
  vpc_security_group_ids      = [aws_security_group.data.id]
  publicly_accessible         = false
  backup_retention_period     = 7
  deletion_protection         = true
  final_snapshot_identifier   = "creditflow-final"
}
resource "aws_elasticache_subnet_group" "redis" {
  name       = "creditflow"
  subnet_ids = var.private_subnets
}
resource "aws_elasticache_replication_group" "redis" {
  replication_group_id       = "creditflow"
  description                = "Immutable credit policy cache"
  node_type                  = "cache.t4g.micro"
  num_cache_clusters         = 1
  engine                     = "redis"
  engine_version             = "7.1"
  at_rest_encryption_enabled = true
  transit_encryption_enabled = true
  subnet_group_name          = aws_elasticache_subnet_group.redis.name
  security_group_ids         = [aws_security_group.data.id]
}
resource "aws_sqs_queue" "dead" {
  name                      = "creditflow-dead"
  sqs_managed_sse_enabled   = true
  message_retention_seconds = 1209600
}
resource "aws_sqs_queue" "work" {
  name                       = "creditflow"
  sqs_managed_sse_enabled    = true
  visibility_timeout_seconds = 90
  redrive_policy             = jsonencode({ deadLetterTargetArn = aws_sqs_queue.dead.arn, maxReceiveCount = 5 })
}
resource "aws_s3_bucket" "audit" { bucket_prefix = "creditflow-audit-" }
resource "aws_s3_bucket_public_access_block" "private" {
  bucket                  = aws_s3_bucket.audit.id
  block_public_acls       = true
  ignore_public_acls      = true
  block_public_policy     = true
  restrict_public_buckets = true
}
resource "aws_cloudwatch_log_group" "app" {
  name_prefix       = "/ecs/creditflow/"
  retention_in_days = 30
}
locals {
  assume  = jsonencode({ Version = "2012-10-17", Statement = [{ Effect = "Allow", Principal = { Service = "ecs-tasks.amazonaws.com" }, Action = "sts:AssumeRole" }] })
  secrets = { DB_PASSWORD = var.runtime_password_arn, JWT_SECRET = var.jwt_secret_arn, INTERNAL_KEY = var.internal_secret_arn }
  logs    = { logDriver = "awslogs", options = { "awslogs-group" = aws_cloudwatch_log_group.app.name, "awslogs-region" = var.region, "awslogs-stream-prefix" = "credit" } }
}
resource "aws_iam_role" "execution" { assume_role_policy = local.assume }
resource "aws_iam_role" "app" { assume_role_policy = local.assume }
resource "aws_iam_role_policy_attachment" "pull" {
  role       = aws_iam_role.execution.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}
resource "aws_iam_role_policy" "inject" {
  role   = aws_iam_role.execution.id
  policy = jsonencode({ Version = "2012-10-17", Statement = [{ Effect = "Allow", Action = "secretsmanager:GetSecretValue", Resource = values(local.secrets) }] })
}
resource "aws_iam_role_policy" "work" {
  role = aws_iam_role.app.id
  policy = jsonencode({ Version = "2012-10-17", Statement = [
    { Effect = "Allow", Action = ["sqs:SendMessage", "sqs:ReceiveMessage", "sqs:DeleteMessage"], Resource = aws_sqs_queue.work.arn },
  { Effect = "Allow", Action = "s3:PutObject", Resource = "${aws_s3_bucket.audit.arn}/audit/*" }] })
}
resource "aws_ecs_cluster" "app" { name = "creditflow" }
resource "aws_ecs_task_definition" "app" {
  family                   = "creditflow"
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  cpu                      = "512"
  memory                   = "1024"
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.app.arn
  container_definitions = jsonencode([
    { name = "gateway", image = var.gateway_image, essential = true, logConfiguration = local.logs,
    portMappings = [{ containerPort = 8088 }], environment = [{ name = "API_HOST", value = "127.0.0.1" }] },
    { name    = "backend", image = var.backend_image, essential = true, logConfiguration = local.logs,
      secrets = [for k, v in local.secrets : { name = k, valueFrom = v }],
      environment = [for k, v in {
        DB_URL                        = "jdbc:postgresql://${aws_db_instance.db.endpoint}/credit?sslmode=verify-full&sslrootcert=/app-certs/global-bundle.pem"
        DB_USER                       = var.runtime_user
        REDIS_HOST                    = aws_elasticache_replication_group.redis.primary_endpoint_address
        SPRING_DATA_REDIS_SSL_ENABLED = "true"
        QUEUE_URL                     = aws_sqs_queue.work.url
        AUDIT_BUCKET                  = aws_s3_bucket.audit.id
        AWS_REGION                    = var.region
  } : { name = k, value = v }] }])
}
resource "aws_ecs_service" "app" {
  name                              = "creditflow"
  cluster                           = aws_ecs_cluster.app.id
  task_definition                   = aws_ecs_task_definition.app.arn
  desired_count                     = var.start ? 1 : 0
  launch_type                       = "FARGATE"
  health_check_grace_period_seconds = 120
  network_configuration {
    subnets          = var.private_subnets
    security_groups  = [aws_security_group.task.id]
    assign_public_ip = false
  }
  load_balancer {
    target_group_arn = var.target_group_arn
    container_name   = "gateway"
    container_port   = 8088
  }
}
output "db_host" { value = aws_db_instance.db.address }
