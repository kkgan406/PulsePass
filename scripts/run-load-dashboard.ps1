$ErrorActionPreference = 'Stop'
& python (Join-Path $PSScriptRoot 'load_dashboard.py') @args
if ($LASTEXITCODE -ne 0) { throw 'Load dashboard command failed; inspect .local/evidence/load-dashboard.' }
