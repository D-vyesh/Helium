[CmdletBinding()]
param(
    [string]$KubeconfigPath = "",
    [string]$ImageTag = "latest",
    [string]$Namespace = "helium"
)

$ErrorActionPreference = "Stop"

if ($KubeconfigPath -ne "") {
    if (-not (Test-Path $KubeconfigPath)) {
        throw "Kubeconfig not found at $KubeconfigPath"
    }
    $env:KUBECONFIG = (Resolve-Path $KubeconfigPath).Path
}

function Invoke-Kubectl {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$Args)
    & kubectl @Args
    if ($LASTEXITCODE -ne 0) {
        throw "kubectl failed (exit $LASTEXITCODE): kubectl $($Args -join ' ')"
    }
}

function New-RandomSecret {
    param([int]$Bytes = 48)
    $buffer = New-Object byte[] $Bytes
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($buffer)
    return [Convert]::ToBase64String($buffer)
}

Write-Host "Checking Kubernetes cluster connectivity..." -ForegroundColor Cyan
Invoke-Kubectl cluster-info | Out-Null

# Ensure namespace exists before managing secrets
$nsYaml = Invoke-Kubectl create namespace $Namespace --dry-run=client -o yaml
$nsYaml | kubectl apply -f -
if ($LASTEXITCODE -ne 0) {
    throw "kubectl apply namespace failed (exit $LASTEXITCODE)"
}

# Create strong random secrets once (never overwrite existing live secrets)
$existingSecret = Invoke-Kubectl -n $Namespace get secret helium-backend-secrets --ignore-not-found -o name
if ([string]::IsNullOrWhiteSpace($existingSecret)) {
    Write-Host "Creating helium-backend-secrets with generated CSPRNG credentials..." -ForegroundColor Yellow
    $jwtSecret = New-RandomSecret -Bytes 48
    $totpKey = New-RandomSecret -Bytes 32
    $apiPepper = New-RandomSecret -Bytes 48
    $dbPass = (New-RandomSecret -Bytes 24) -replace '[+/=]', 'A'
    $redisPass = (New-RandomSecret -Bytes 24) -replace '[+/=]', 'B'

    Invoke-Kubectl -n $Namespace create secret generic helium-backend-secrets `
        "--from-literal=HELIUM_DB_USERNAME=helium" `
        "--from-literal=HELIUM_DB_PASSWORD=$dbPass" `
        "--from-literal=HELIUM_REDIS_PASSWORD=$redisPass" `
        "--from-literal=HELIUM_JWT_SECRET=$jwtSecret" `
        "--from-literal=HELIUM_TOTP_ENCRYPTION_KEY=$totpKey" `
        "--from-literal=HELIUM_API_KEY_PEPPER=$apiPepper" `
        "--from-literal=HELIUM_API_KEY_PREVIOUS_PEPPER="
} else {
    Write-Host "Reusing existing helium-backend-secrets in namespace '$Namespace'." -ForegroundColor Green
}

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$overlayPath = Join-Path $repoRoot "infra\aws\k8s"

Write-Host "Applying lean AWS Kubernetes manifests from $overlayPath..." -ForegroundColor Cyan
Invoke-Kubectl apply -k $overlayPath

if ($ImageTag -ne "latest") {
    Write-Host "Pinning backend image tag to $ImageTag..." -ForegroundColor Cyan
    Invoke-Kubectl -n $Namespace set image deployment/helium-backend "backend=ghcr.io/d-vyesh/helium-backend:$ImageTag"
}

Write-Host "Waiting for PostgreSQL and Redis..." -ForegroundColor Cyan
Invoke-Kubectl -n $Namespace rollout status statefulset/helium-postgres --timeout=180s
Invoke-Kubectl -n $Namespace rollout status statefulset/helium-redis --timeout=180s

Write-Host "Waiting for Helium backend readiness..." -ForegroundColor Cyan
Invoke-Kubectl -n $Namespace rollout status deployment/helium-backend --timeout=240s

Write-Host "`nCluster summary:" -ForegroundColor Green
Invoke-Kubectl -n $Namespace get pods,svc,ingress,hpa
