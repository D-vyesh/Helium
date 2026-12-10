variable "aws_region" {
  description = "AWS region for low-latency India access and Binance reachability"
  type        = string
  default     = "ap-south-1"
}

variable "project_name" {
  description = "Resource name prefix"
  type        = string
  default     = "helium"
}

variable "environment" {
  description = "Deployment environment tag"
  type        = string
  default     = "staging"
}

variable "instance_type" {
  description = "ARM64 Graviton2 EC2 instance type (t4g.medium = 2 vCPU / 4 GiB ~$24.50/mo in ap-south-1)"
  type        = string
  default     = "t4g.medium"
}

variable "root_volume_gb" {
  description = "Encrypted gp3 root EBS size in GiB (holds OS, container images, Postgres & Redis PVCs)"
  type        = number
  default     = 25
}

variable "admin_cidr" {
  description = "Optional CIDR (e.g. 203.0.113.10/32) allowed to access SSH (22) and Kubernetes API (6443). Leave empty to use AWS SSM Session Manager only."
  type        = string
  default     = ""
}

variable "ssh_key_name" {
  description = "Optional existing EC2 Key Pair name for SSH access (leave empty when using AWS SSM Session Manager)"
  type        = string
  default     = ""
}

variable "restrict_http_to_cloudflare" {
  description = "When true, restricts ports 80/443 strictly to Cloudflare proxy IPv4 ranges"
  type        = bool
  default     = false
}

variable "budget_alert_email" {
  description = "Email address for AWS $100 free-credit budget alerts ($50, $80, $95 thresholds). Leave empty to skip."
  type        = string
  default     = ""
}
