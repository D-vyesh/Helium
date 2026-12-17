variable "aws_region" {
  description = "AWS region permitted by org SCP with low-latency Binance reachability (Sydney)"
  type        = string
  default     = "ap-southeast-2"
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
  description = "Free-tier-eligible EC2 instance type in ap-southeast-2 (m7i-flex.large = 2 vCPU / 8 GiB RAM x86_64)"
  type        = string
  default     = "m7i-flex.large"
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

variable "enable_kms_custody" {
  description = "When true, creates a secp256k1 AWS KMS signing key (ETH hot wallet) and lets the k3s node role sign with it"
  type        = bool
  default     = false
}

variable "kms_eth_key_alias" {
  description = "KMS alias for the ETH hot wallet signing key. Use this exact value as the custody Key Alias in Helium admin."
  type        = string
  default     = "alias/helium-eth-hot"
}
