$ErrorActionPreference = 'Stop'
& python (Join-Path $PSScriptRoot 'local_runtime.py') start @args
if ($LASTEXITCODE -ne 0) { throw 'Local startup failed; see .local/dev logs.' }
