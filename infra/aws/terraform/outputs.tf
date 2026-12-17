output "elastic_ip" {
  description = "Static Elastic IP to point Cloudflare DNS A record (e.g. api.divyesh.site) to"
  value       = aws_eip.k3s.public_ip
}

output "instance_id" {
  description = "EC2 instance ID (use with aws ssm start-session --target <id>)"
  value       = aws_instance.k3s.id
}

output "s3_backup_bucket" {
  description = "S3 bucket receiving daily PostgreSQL dumps"
  value       = aws_s3_bucket.backups.id
}

output "ssm_connect_command" {
  description = "Connect securely without SSH port 22 via AWS Systems Manager"
  value       = "aws ssm start-session --region ${var.aws_region} --target ${aws_instance.k3s.id}"
}

output "fetch_kubeconfig_hint" {
  description = "Command to copy kubeconfig once k3s finishes bootstrapping (~90s after boot)"
  value       = var.admin_cidr != "" && var.ssh_key_name != "" ? "scp ubuntu@${aws_eip.k3s.public_ip}:/etc/rancher/k3s/k3s.yaml ./kubeconfig.yaml" : "Run via SSM: sudo cat /etc/rancher/k3s/k3s.yaml (and replace 127.0.0.1 with ${aws_eip.k3s.public_ip} if admin_cidr allows 6443)"
}

output "kms_eth_hot_key_arn" {
  description = "ARN of the ETH hot wallet KMS signing key (empty unless enable_kms_custody=true)"
  value       = var.enable_kms_custody ? aws_kms_key.eth_hot[0].arn : ""
}

output "kms_eth_hot_key_alias" {
  description = "KMS alias to enter as the custody Key Alias in Helium admin (empty unless enable_kms_custody=true)"
  value       = var.enable_kms_custody ? aws_kms_alias.eth_hot[0].name : ""
}
