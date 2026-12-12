$ErrorActionPreference = 'Stop'
& python (Join-Path $PSScriptRoot 'local_runtime.py') init @args
if ($LASTEXITCODE -ne 0) { throw 'Local initialization failed; see .local/dev logs.' }
