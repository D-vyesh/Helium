<#
.SYNOPSIS
    Turns on Helium's real on-chain wallet on the AWS k3s server through AWS SSM (no kubeconfig needed).

.DESCRIPTION
    1. Reads HELIUM_ETH_RPC_NODES and HELIUM_ETH_CUSTODY_ADDRESS from the repo's .env (or the current
       environment). Their values are never printed.
    2. Reads the wallet flags (HELIUM_WALLET_*, HELIUM_CUSTODY_*, HELIUM_AWS_KMS_*) from
       infra/aws/k8s/configmap-patch.yaml, so that file stays the single source of truth.
    3. Sends one `aws ssm send-command` to the server that
         - merges the two values into the helium-backend-secrets Secret,
         - merges the flags into the helium-backend-config ConfigMap,
         - restarts deployment/helium-backend and waits for it to be ready.
       The restart keeps the image tag the deployment is pinned to; it never changes the image.
    4. Waits for the SSM command and prints its output.

    Security note: SSM keeps the command text in its history, and that text contains the base64 of
    the RPC URL (which holds your Alchemy/Infura key). Only people with SSM access to this AWS account
    can read it. That is acceptable for testnet keys; also limit the key in the Alchemy dashboard
    (Settings -> Allowlist) to the server IP 15.135.10.25. For mainnet, rotate the key afterwards.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\infra\aws\set-crypto-config.ps1 -DryRun
    powershell -ExecutionPolicy Bypass -File .\infra\aws\set-crypto-config.ps1
#>
[CmdletBinding()]
param(
    [string]$InstanceId = "i-008a28852c855118a",
    [string]$Region = "ap-southeast-2",
    [string]$Namespace = "helium",
    [string]$EnvFile = "",
    [switch]$DryRun
)

$ErrorActionPreference = "Stop"

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
if ($EnvFile -eq "") {
    $EnvFile = Join-Path $repoRoot ".env"
}

function Read-DotEnvValues {
    param([string]$Path)
    $map = @{}
    if (-not (Test-Path $Path)) {
        return $map
    }
    foreach ($line in Get-Content -Path $Path) {
        $trimmed = $line.Trim()
        if ($trimmed -eq "" -or $trimmed.StartsWith("#")) {
            continue
        }
        $eqIndex = $trimmed.IndexOf("=")
        if ($eqIndex -le 0) {
            continue
        }
        $k = $trimmed.Substring(0, $eqIndex).Trim()
        $v = $trimmed.Substring($eqIndex + 1).Trim()
        if ($v.Length -ge 2 -and (($v.StartsWith('"') -and $v.EndsWith('"')) -or ($v.StartsWith("'") -and $v.EndsWith("'")))) {
            $v = $v.Substring(1, $v.Length - 2)
        }
        $map[$k] = $v
    }
    return $map
}

function Get-ConfigValue {
    param([hashtable]$DotEnv, [string]$Name)
    $fromEnv = [Environment]::GetEnvironmentVariable($Name)
    if (-not [string]::IsNullOrWhiteSpace($fromEnv)) {
        return $fromEnv.Trim()
    }
    if ($DotEnv.ContainsKey($Name) -and -not [string]::IsNullOrWhiteSpace($DotEnv[$Name])) {
        return $DotEnv[$Name].Trim()
    }
    return ""
}

function ConvertTo-Base64Utf8 {
    param([string]$Value)
    return [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($Value))
}

# ---- 1. Secret values -------------------------------------------------------
$dotEnv = Read-DotEnvValues -Path $EnvFile
$rpcNodes = Get-ConfigValue -DotEnv $dotEnv -Name "HELIUM_ETH_RPC_NODES"
$custodyAddress = Get-ConfigValue -DotEnv $dotEnv -Name "HELIUM_ETH_CUSTODY_ADDRESS"

if ($rpcNodes -eq "") {
    throw "HELIUM_ETH_RPC_NODES is empty. Add your Sepolia RPC URL(s) to $EnvFile (runbook step 2)."
}
foreach ($node in $rpcNodes.Split(",")) {
    if ($node.Trim() -notmatch '^https://\S+$') {
        throw "Every entry in HELIUM_ETH_RPC_NODES must be an https:// URL (entries are comma-separated, no spaces)."
    }
}
if ($custodyAddress -notmatch '^0x[0-9a-fA-F]{40}$') {
    throw "HELIUM_ETH_CUSTODY_ADDRESS must be the 0x... address printed by scripts/custody/kms-eth-address.mjs (runbook step 3)."
}

$secretPatch = @{
    data = @{
        HELIUM_ETH_RPC_NODES       = ConvertTo-Base64Utf8 $rpcNodes
        HELIUM_ETH_CUSTODY_ADDRESS = ConvertTo-Base64Utf8 $custodyAddress
    }
} | ConvertTo-Json -Compress

# ---- 2. ConfigMap flags from configmap-patch.yaml ----------------------------
$configMapFile = Join-Path $repoRoot "infra\aws\k8s\configmap-patch.yaml"
$flags = [ordered]@{}
foreach ($line in Get-Content -Path $configMapFile) {
    if ($line -match '^\s+(HELIUM_(WALLET|CUSTODY|AWS_KMS)_[A-Z0-9_]+):\s*"?([^"#]*?)"?\s*$') {
        $flags[$Matches[1]] = $Matches[3].Trim()
    }
}
if ($flags.Count -eq 0) {
    throw "No HELIUM_WALLET_* / HELIUM_CUSTODY_* / HELIUM_AWS_KMS_* keys found in $configMapFile"
}
$configMapPatch = @{ data = $flags } | ConvertTo-Json -Compress

Write-Host "Target: instance $InstanceId ($Region), namespace '$Namespace'" -ForegroundColor Cyan
Write-Host "Secret keys to set:   HELIUM_ETH_RPC_NODES ($($rpcNodes.Split(',').Count) node(s)), HELIUM_ETH_CUSTODY_ADDRESS ($custodyAddress)"
Write-Host "ConfigMap flags to set:"
foreach ($key in $flags.Keys) {
    Write-Host ("  {0} = {1}" -f $key, $flags[$key])
}

if ($DryRun) {
    Write-Host "`nDry run: nothing was sent." -ForegroundColor Yellow
    return
}

# ---- 3. Remote script ---------------------------------------------------------
$secretB64 = ConvertTo-Base64Utf8 $secretPatch
$configB64 = ConvertTo-Base64Utf8 $configMapPatch
$commands = @(
    "set -eu",
    "umask 077",
    "WORK=`$(mktemp -d)",
    "trap 'rm -rf `"`$WORK`"' EXIT",
    "echo '$secretB64' | base64 -d > `"`$WORK/secret.json`"",
    "echo '$configB64' | base64 -d > `"`$WORK/config.json`"",
    "k3s kubectl -n $Namespace patch secret helium-backend-secrets --type merge --patch-file `"`$WORK/secret.json`"",
    "k3s kubectl -n $Namespace patch configmap helium-backend-config --type merge --patch-file `"`$WORK/config.json`"",
    "k3s kubectl -n $Namespace rollout restart deployment/helium-backend",
    "k3s kubectl -n $Namespace rollout status deployment/helium-backend --timeout=300s",
    "k3s kubectl -n $Namespace get deployment helium-backend -o jsonpath='{.spec.template.spec.containers[0].image}'; echo",
    "echo 'Wallet config applied.'"
)

$paramsFile = [System.IO.Path]::GetTempFileName()
try {
    $paramsJson = @{ commands = $commands } | ConvertTo-Json -Compress
    [System.IO.File]::WriteAllText($paramsFile, $paramsJson, (New-Object System.Text.UTF8Encoding $false))
    $paramsUri = "file://" + ($paramsFile -replace '\\', '/')

    Write-Host "`nSending SSM command..." -ForegroundColor Cyan
    $commandId = & aws ssm send-command `
        --region $Region `
        --instance-ids $InstanceId `
        --document-name "AWS-RunShellScript" `
        --comment "Helium: apply wallet config and restart backend" `
        --parameters $paramsUri `
        --query "Command.CommandId" `
        --output text
    if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($commandId)) {
        throw "aws ssm send-command failed (exit $LASTEXITCODE)"
    }
    $commandId = $commandId.Trim()
    Write-Host "SSM command id: $commandId"
} finally {
    Remove-Item -Path $paramsFile -Force -ErrorAction SilentlyContinue
}

# ---- 4. Wait for the result --------------------------------------------------------
$deadline = (Get-Date).AddMinutes(8)
$status = "Pending"
$invocation = $null
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 5
    $raw = & aws ssm get-command-invocation --region $Region --command-id $commandId --instance-id $InstanceId --output json 2>$null
    if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace(($raw -join ""))) {
        continue
    }
    $invocation = ($raw -join "`n") | ConvertFrom-Json
    $status = $invocation.Status
    if ($status -notin @("Pending", "InProgress", "Delayed")) {
        break
    }
    Write-Host "  ...$status"
}

if ($null -ne $invocation) {
    if ($invocation.StandardOutputContent) {
        Write-Host "`n--- server output ---"
        Write-Host $invocation.StandardOutputContent
    }
    if ($invocation.StandardErrorContent) {
        Write-Host "--- server errors ---" -ForegroundColor Yellow
        Write-Host $invocation.StandardErrorContent
    }
}

if ($status -ne "Success") {
    throw "SSM command ended with status '$status'. Check the output above, or run: aws ssm get-command-invocation --region $Region --command-id $commandId --instance-id $InstanceId"
}
Write-Host "`nDone. Next: runbook step 7 (admin setup)." -ForegroundColor Green
