# =============================================================================
# S3 Bucket -- Private PostgreSQL Backups
# =============================================================================
# scripts/backup-postgres.sh copies nightly dumps to s3://<this bucket>/db-backups/ when
# DB_BACKUP_S3_BUCKET is set on EC2. The image bucket is served by the public CDN, so dumps
# must never go there. Nothing here is created while var.db_backup_bucket_name is empty.
#
# The app's IAM user gets PutObject on db-backups/* and the bucket policy denies it every other
# S3 action here, whatever its console-managed policy allows. It can still overwrite a dump, so
# Object Lock (governance mode) keeps every version for db_backup_retention_days from its upload,
# so the lifecycle can drop noncurrent versions a day after they stop being current: a dump lives
# about retention + 1 day, and an overwritten one is still held until its lock ends. Restores, and
# any early cleanup (s3:BypassGovernanceRetention), use the owner's own credentials.
# =============================================================================

locals {
  db_backups_enabled = var.db_backup_bucket_name != ""
}

resource "aws_s3_bucket" "db_backups" {
  count  = local.db_backups_enabled ? 1 : 0
  bucket = var.db_backup_bucket_name

  object_lock_enabled = true

  lifecycle {
    prevent_destroy = true

    precondition {
      condition     = var.db_backup_bucket_name != var.s3_bucket_name
      error_message = "db_backup_bucket_name must not be the public image bucket."
    }
  }
}

resource "aws_s3_bucket_public_access_block" "db_backups" {
  count  = local.db_backups_enabled ? 1 : 0
  bucket = aws_s3_bucket.db_backups[0].id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_ownership_controls" "db_backups" {
  count  = local.db_backups_enabled ? 1 : 0
  bucket = aws_s3_bucket.db_backups[0].id

  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "db_backups" {
  count  = local.db_backups_enabled ? 1 : 0
  bucket = aws_s3_bucket.db_backups[0].id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_versioning" "db_backups" {
  count  = local.db_backups_enabled ? 1 : 0
  bucket = aws_s3_bucket.db_backups[0].id

  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_object_lock_configuration" "db_backups" {
  count  = local.db_backups_enabled ? 1 : 0
  bucket = aws_s3_bucket.db_backups[0].id

  depends_on = [aws_s3_bucket_versioning.db_backups]

  rule {
    default_retention {
      mode = "GOVERNANCE"
      days = var.db_backup_retention_days
    }
  }
}

resource "aws_s3_bucket_lifecycle_configuration" "db_backups" {
  count  = local.db_backups_enabled ? 1 : 0
  bucket = aws_s3_bucket.db_backups[0].id

  depends_on = [aws_s3_bucket_versioning.db_backups]

  rule {
    id     = "expire-old-dumps"
    status = "Enabled"

    filter {
      prefix = "db-backups/"
    }

    expiration {
      days = var.db_backup_retention_days
    }

    noncurrent_version_expiration {
      noncurrent_days = 1
    }

    abort_incomplete_multipart_upload {
      days_after_initiation = 1
    }
  }
}

resource "aws_s3_bucket_policy" "db_backups" {
  count  = local.db_backups_enabled ? 1 : 0
  bucket = aws_s3_bucket.db_backups[0].id

  depends_on = [aws_s3_bucket_public_access_block.db_backups]

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "DenyInsecureTransport"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3:*"
        Resource = [
          aws_s3_bucket.db_backups[0].arn,
          "${aws_s3_bucket.db_backups[0].arn}/*",
        ]
        Condition = {
          Bool = {
            "aws:SecureTransport" = "false"
          }
        }
      },
      {
        Sid    = "DenyAppUserExceptPut"
        Effect = "Deny"
        Principal = {
          AWS = aws_iam_user.portfolio_s3_uploader.arn
        }
        NotAction = "s3:PutObject"
        Resource = [
          aws_s3_bucket.db_backups[0].arn,
          "${aws_s3_bucket.db_backups[0].arn}/*",
        ]
      }
    ]
  })
}

resource "aws_iam_user_policy" "db_backup_put" {
  count = local.db_backups_enabled ? 1 : 0
  name  = "${var.project_name}-db-backup-put"
  user  = aws_iam_user.portfolio_s3_uploader.name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid      = "PutDbBackups"
        Effect   = "Allow"
        Action   = "s3:PutObject"
        Resource = "${aws_s3_bucket.db_backups[0].arn}/db-backups/*"
      }
    ]
  })
}
