$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$EnvFile = Join-Path $RepoRoot ".env"

if (Test-Path $EnvFile) {
  Get-Content $EnvFile | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)\s*$') {
      $k = $Matches[1].Trim()
      $v = $Matches[2].Trim()
      [Environment]::SetEnvironmentVariable($k, $v, "Process")
    }
  }
}

$env:BACKEND_URL = if ($env:BACKEND_URL) { $env:BACKEND_URL } else { "http://localhost:8080" }
$env:WORKSPACES_ROOT = Join-Path $RepoRoot "workspaces"

Write-Host "Khoi dong Local Delivery Worker (Sandbox: $env:WORKSPACES_ROOT)..." -ForegroundColor Cyan
Push-Location $PSScriptRoot
try {
  node worker.mjs
} finally {
  Pop-Location
}
