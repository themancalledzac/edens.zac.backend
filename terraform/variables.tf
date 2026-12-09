# =============================================================================
# Variables
# =============================================================================
# All configurable values for the portfolio infrastructure.
# Sensitive or environment-specific values belong in terraform.tfvars (not committed).
# =============================================================================

variable "aws_region" {
  description = "AWS region for all resources"
  type        = string
  default     = "us-west-2"
}

variable "instance_type" {
  description = "EC2 instance type"
  type        = string
  default     = "t3.micro"
}

variable "vpc_id" {
  description = "VPC ID where the EC2 instance and security group live"
  type        = string
}

variable "subnet_id" {
  description = "Subnet ID to launch the EC2 instance into"
  type        = string
}

variable "ec2_ami_id" {
  description = "AMI ID for the EC2 instance -- get the current value from the AWS console (EC2 > Instances)"
  type        = string
}

variable "key_pair_name" {
  description = "Name of the existing EC2 key pair for SSH access"
  type        = string
}

variable "ssh_allowed_cidr" {
  description = "Your IP in CIDR notation for SSH access (e.g., 203.0.113.10/32)"
  type        = string
}

variable "s3_bucket_name" {
  description = "Name of the existing S3 bucket for portfolio images"
  type        = string
}

variable "db_backup_bucket_name" {
  description = <<-EOT
    Name of the private S3 bucket for PostgreSQL dumps (see backups.tf). Must differ from
    s3_bucket_name. Leave empty (the default) to create no backup bucket.
  EOT
  type        = string
  default     = ""
}

variable "db_backup_retention_days" {
  description = "Days each dump is kept and Object Lock protected in the backup bucket. STANDARD_IA bills 30 days minimum."
  type        = number
  default     = 30

  validation {
    condition     = var.db_backup_retention_days >= 30
    error_message = "db_backup_retention_days must be at least 30 (STANDARD_IA bills 30 days minimum anyway)."
  }
}

variable "api_origin_domain" {
  description = <<-EOT
    Public domain of the Caddy/EC2 API origin (e.g. "api.zacedens.com"), used to front
    /api/read/* with CloudFront. Host only -- no scheme, no trailing slash.

    Leave empty (the default) to skip the API origin entirely: the origin, cache policy,
    origin request policy, and ordered cache behavior are all conditional on this value, so
    an unset domain leaves the distribution exactly as it is today.
  EOT
  type        = string
  default     = ""

  validation {
    condition     = !can(regex("^https?://|/$", var.api_origin_domain))
    error_message = "api_origin_domain must be a bare host (no scheme, no trailing slash)."
  }
}

variable "project_name" {
  description = "Project name used for tagging and naming resources"
  type        = string
  default     = "portfolio"
}

variable "environment" {
  description = "Environment name (e.g., production, staging)"
  type        = string
  default     = "production"
}

variable "backend_port_8080_public" {
  description = <<-EOT
    Keep the plain-HTTP backend port 8080 open to the internet. Defaults to true, which is
    today's setup: Amplify calls http://<ip>:8080. Set to false only after Amplify's API_URL
    points at https://<api domain> and login works (ai_docs/ai_api_https_cutover.md).
  EOT
  type        = bool
  default     = true
}

variable "api_https_ports_open" {
  description = "Open ports 80 and 443 to the internet for Caddy. Defaults to false, so a plain apply opens nothing (ai_docs/ai_api_https_cutover.md)."
  type        = bool
  default     = false
}

variable "create_elastic_ip" {
  description = <<-EOT
    Allocate an Elastic IP and attach it to the instance. Defaults to false. Turning it on
    changes the instance's public IP immediately, so update the DNS record (and API_URL if it
    still uses the IP) right after the apply.
  EOT
  type        = bool
  default     = false
}
