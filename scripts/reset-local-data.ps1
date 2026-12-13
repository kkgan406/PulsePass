$ErrorActionPreference = 'Stop'
& python (Join-Path $PSScriptRoot 'reset_local_data.py') @args
if ($LASTEXITCODE -ne 0) { throw 'Local data reset failed or was refused; inspect the message above.' }
