# Opt-in AWS KMS hot-wallet key for ETH / ERC-20 withdrawals.
#
# Enable with:  terraform apply -var enable_kms_custody=true
#
# The key is a secp256k1 (ECC_SECG_P256K1) signing key. The private key never leaves KMS;
# the Helium backend pod calls kms:Sign through the EC2 instance role (IMDSv2 hop limit 2).
# Its Ethereum address is derived from the public key with scripts/custody/kms-eth-address.mjs
# and set as HELIUM_ETH_CUSTODY_ADDRESS.
#
# Note: KMS signs only from this one key. It cannot sweep per-user deposit addresses,
# so keep auto-sweep off (see docs/runbooks/real-crypto-setup.md).

resource "aws_kms_key" "eth_hot" {
  count = var.enable_kms_custody ? 1 : 0

  description              = "${var.project_name}-${var.environment} ETH hot wallet signing key (secp256k1)"
  customer_master_key_spec = "ECC_SECG_P256K1"
  key_usage                = "SIGN_VERIFY"
  deletion_window_in_days  = 30

  lifecycle {
    # Destroying this key makes any funds on its address unrecoverable.
    prevent_destroy = true
  }

  tags = {
    Name = "${var.project_name}-${var.environment}-eth-hot"
  }
}

resource "aws_kms_alias" "eth_hot" {
  count = var.enable_kms_custody ? 1 : 0

  name          = var.kms_eth_key_alias
  target_key_id = aws_kms_key.eth_hot[0].key_id
}

resource "aws_iam_role_policy" "kms_custody" {
  count = var.enable_kms_custody ? 1 : 0

  name = "${var.project_name}-${var.environment}-kms-custody"
  role = aws_iam_role.k3s_node.id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = ["kms:Sign", "kms:GetPublicKey", "kms:DescribeKey"]
        Resource = [aws_kms_key.eth_hot[0].arn]
      }
    ]
  })
}
