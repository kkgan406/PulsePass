$ErrorActionPreference = 'Stop'
& python (Join-Path $PSScriptRoot 'local_runtime.py') stop @args
if ($LASTEXITCODE -ne 0) { throw 'Local stop failed; see .local/dev logs.' }
