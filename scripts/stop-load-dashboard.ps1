$ErrorActionPreference = 'Stop'
& python (Join-Path $PSScriptRoot 'load_dashboard.py') --stop
if ($LASTEXITCODE -ne 0) { throw 'Load dashboard stop failed.' }
