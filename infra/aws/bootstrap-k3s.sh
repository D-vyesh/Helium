#!/usr/bin/env bash
set -euo pipefail

LOG_FILE="/var/log/helium-bootstrap.log"
exec > >(tee -a "$LOG_FILE") 2>&1

echo "=== Helium k3s bootstrap starting at $(date -u) ==="

# 1. Tune Linux kernel networking (TCP BBR + larger socket queues) for low-latency HTTP & WebSockets
cat <<'EOF' > /etc/sysctl.d/99-helium-net.conf
net.core.default_qdisc = fq
net.ipv4.tcp_congestion_control = bbr
net.core.somaxconn = 4096
net.ipv4.tcp_max_syn_backlog = 4096
vm.swappiness = 10
EOF
sysctl --system

# 2. Install base utilities + AWS CLI for S3 backup sync
export DEBIAN_FRONTEND=noninteractive
apt-get update -y
apt-get install -y curl ca-certificates unzip
if ! command -v aws >/dev/null 2>&1; then
  ARCH=$(uname -m)
  curl -fsSL "https://awscli.amazonaws.com/awscli-exe-linux-$ARCH.zip" -o /tmp/awscliv2.zip
  unzip -q /tmp/awscliv2.zip -d /tmp
  /tmp/aws/install
  rm -rf /tmp/aws /tmp/awscliv2.zip
fi

# 3. Verify Binance API connectivity from this AWS region (ap-southeast-2)
BINANCE_STATUS=$(curl -sS -o /dev/null -w "%%{http_code}" --max-time 8 "https://api.binance.com/api/v3/ping" || echo "ERR")
echo "Binance REST ping HTTP status: $BINANCE_STATUS"

# 4. Install lightweight CNCF Kubernetes (k3s) with built-in Traefik & local-path storage
curl -sfL https://get.k3s.io | INSTALL_K3S_EXEC="server --write-kubeconfig-mode=644 --kubelet-arg=eviction-hard=memory.available<150Mi" sh -

# Configure Traefik persistent Let's Encrypt ACME HTTP-01 solver
mkdir -p /var/lib/rancher/k3s/server/manifests
cat <<'EOF' > /var/lib/rancher/k3s/server/manifests/traefik-config.yaml
apiVersion: helm.cattle.io/v1
kind: HelmChartConfig
metadata:
  name: traefik
  namespace: kube-system
spec:
  valuesContent: |-
    podSecurityContext:
      runAsNonRoot: true
      runAsUser: 65532
      runAsGroup: 65532
      fsGroup: 65532
      fsGroupChangePolicy: "OnRootMismatch"
    persistence:
      enabled: true
      size: 128Mi
      path: /data
    additionalArguments:
      - "--certificatesresolvers.letsencrypt.acme.email=divyeshv.work@gmail.com"
      - "--certificatesresolvers.letsencrypt.acme.storage=/data/acme.json"
      - "--certificatesresolvers.letsencrypt.acme.httpchallenge=true"
      - "--certificatesresolvers.letsencrypt.acme.httpchallenge.entrypoint=web"
EOF

# Wait for k3s node Ready
export KUBECONFIG=/etc/rancher/k3s/k3s.yaml
for i in $(seq 1 40); do
  if kubectl get nodes | grep -q " Ready"; then
    break
  fi
  sleep 3
done

# Make kubeconfig accessible to ubuntu user for convenience
mkdir -p /home/ubuntu/.kube
cp /etc/rancher/k3s/k3s.yaml /home/ubuntu/.kube/config
chown -R ubuntu:ubuntu /home/ubuntu/.kube

# 5. Prepare host backup folder and daily S3 sync cron (02:00 IST)
mkdir -p /var/backups/helium
S3_BUCKET="${s3_backup_bucket}"
AWS_REGION="${aws_region}"
if [ -n "$S3_BUCKET" ]; then
  cat <<CRON > /etc/cron.d/helium-s3-backup
30 20 * * * root aws s3 sync /var/backups/helium "s3://$S3_BUCKET/postgres/" --region "$AWS_REGION" --only-show-errors >/dev/null 2>&1
CRON
  chmod 644 /etc/cron.d/helium-s3-backup
fi

echo "=== Helium k3s bootstrap completed at $(date -u) ==="
