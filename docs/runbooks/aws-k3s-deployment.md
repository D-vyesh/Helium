# AWS + Kubernetes (`k3s`) Lean Deployment Runbook (`ap-southeast-2`)

This runbook deploys the HELIUM backend (`backend/helium-core`), PostgreSQL 16, and Redis 7 on lightweight CNCF-certified Kubernetes (`k3s`) in **AWS `ap-southeast-2` (Sydney)** with minimum latency and minimal AWS credit burn.

## Cost Estimate (Under \$100 Free Credits)

| Resource | Specification | Monthly Cost (approx.) |
|---|---|---|
| EC2 (`m7i-flex.large`) | 2 vCPU `x86_64`, 8 GiB RAM (Free-Tier eligible) | Free Tier / ~\$0–\$30/mo |
| EBS (`gp3`) | 25 GiB encrypted root + PVCs | ~\$2.40/mo |
| Elastic IP | Attached to running EC2 instance | \$0.00/mo |
| S3 Backups + Cloudflare DNS/TLS | Daily `pg_dump`, edge HTTP/3 + WSS | <\$0.50/mo |
| **Total** | **Zero EKS (\$73) / NAT (\$32) / ALB (\$18) fees** | **~\$33/mo (~3 months on \$100)** |

## Prerequisites

1. **AWS CLI** (`winget install Amazon.AWSCLI`) configured via `aws configure` (`ap-southeast-2`).
2. **Terraform** (`winget install HashiCorp.Terraform`).
3. **Cloudflare Free DNS** managing `divyesh.site` (for `api.divyesh.site` -> Elastic IP).
4. Push `main` so [cd.yml](file:///d:/Helium/.github/workflows/cd.yml) builds the `linux/arm64` image at `ghcr.io/d-vyesh/helium-backend:latest` (ensure the GHCR package is public or add an `imagePullSecret`).

## 1. Provision AWS Infrastructure (`ap-southeast-2`)

Find your public IP (`(Invoke-RestMethod https://checkip.amazonaws.com).Trim() + "/32"`) if you want SSH/kubectl access, or leave `admin_cidr` empty and connect via AWS SSM.

```powershell
cd d:\Helium\infra\aws\terraform
terraform init
terraform apply `
  -var="admin_cidr=$((Invoke-RestMethod https://checkip.amazonaws.com).Trim())/32" `
  -var="budget_alert_email=your-email@example.com"
```

Wait ~90 seconds after `terraform apply` finishes so `bootstrap-k3s.sh` completes `k3s` installation and checks Binance reachability (`/var/log/helium-bootstrap.log`).

Fetch your cluster kubeconfig (replace `<ELASTIC_IP>` with Terraform's `elastic_ip` output):

```powershell
# Using AWS SSM Session Manager (no SSH key needed):
aws ssm start-session --region ap-southeast-2 --target <INSTANCE_ID>
# Inside session: sudo cat /etc/rancher/k3s/k3s.yaml
# Save locally as d:\Helium\.kube-aws.yaml and replace 127.0.0.1 with <ELASTIC_IP>
```

## 2. Deploy Helium to Kubernetes

If your API subdomain is different from `api.divyesh.site`, update the `host:` in `infra/aws/k8s/ingress-patch.yaml` first.

```powershell
cd d:\Helium
.\infra\aws\deploy.ps1 -KubeconfigPath .\kubeconfig.yaml
```

Check Binance connectivity & startup timing inside the backend pod:

```powershell
kubectl -n helium logs deployment/helium-backend --tail=100
```

Confirm you see:
- `Connected Binance market stream for [BTCUSDT, ETHUSDT, SOLUSDT]`
- `Started HeliumCoreApplication`

## 3. Configure Cloudflare DNS/TLS & Vercel Frontend

1. In **Cloudflare DNS** for `divyesh.site`:
   - Add an **A** record: Name `api` (`api.divyesh.site`), IPv4 `<ELASTIC_IP>`, Proxy status **Proxied** (orange cloud).
   - Under **SSL/TLS → Overview**: choose **Flexible** for immediate HTTP-to-origin edge TLS, or **Full (Strict)** after creating a free 15-year Cloudflare Origin CA certificate and attaching it as a K8s `tls` secret on `helium-ingress`.
   - Under **Network**: verify **WebSockets** and **HTTP/3 (with QUIC)** are enabled.
2. Lock down ports 80/443 strictly to Cloudflare IPs:
   ```powershell
   terraform apply -var="restrict_http_to_cloudflare=true" ...
   ```
3. In **Vercel** (project serving `https://helium.divyesh.site`):
   - `NEXT_PUBLIC_HELIUM_API_BASE_URL=https://api.divyesh.site`
   - `NEXT_PUBLIC_HELIUM_WS_BASE_URL=wss://api.divyesh.site`
   - Trigger a Vercel redeploy (`NEXT_PUBLIC_*` variables are inlined at Next.js build time).

## 4. Verify Latency & Health

```powershell
# Readiness check
Invoke-RestMethod https://api.divyesh.site/actuator/health/readiness

# Live markets feed (no cold start)
Measure-Command { Invoke-RestMethod https://api.divyesh.site/api/v1/markets }
```
