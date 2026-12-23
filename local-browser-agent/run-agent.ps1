param(
  [switch]$Watch,
  [switch]$Headless
)

$ErrorActionPreference = "Stop"
$rootDir = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $rootDir ".env"

if (Test-Path $envFile) {
  Get-Content $envFile | ForEach-Object {
    if ($_ -match '^\s*([^#][^=]+)=(.*)$') {
      $k = $matches[1].Trim()
      $v = $matches[2].Trim()
      if ($k -in @("ADMIN_USERNAME", "ADMIN_PASSWORD", "ADMIN_API_KEY")) {
        [Environment]::SetEnvironmentVariable($k, $v, "Process")
      }
    }
  }
}

Set-Location $PSScriptRoot
if (-not (Test-Path "node_modules")) {
  Write-Host "[LocalAgent] Đang cài đặt Playwright (chỉ cài 1 lần)..."
  npm install --no-audit --no-fund
}

$nodeArgs = @("agent.mjs")
if ($Watch) { $nodeArgs += "--watch" } else { $nodeArgs += "--once" }
if ($Headless) { $nodeArgs += "--headless" }

node @nodeArgs
