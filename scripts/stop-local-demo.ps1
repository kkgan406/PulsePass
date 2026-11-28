$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$statePath = Join-Path $root '.local/phase534-processes.json'
if (!(Test-Path -LiteralPath $statePath)) { Write-Output 'No owned demo process manifest.'; return }
$entries = @(Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json)
foreach ($entry in $entries) {
    $proc = Get-Process -Id $entry.pid -ErrorAction SilentlyContinue
    if ($proc -and $proc.StartTime.ToUniversalTime().Ticks -eq [long]$entry.startedUtcTicks -and $proc.ProcessName -eq 'pwsh') {
        & taskkill.exe /PID $entry.pid /T /F | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Could not stop owned demo process $($entry.pid)." }
    } elseif ($proc) { throw "PID $($entry.pid) no longer matches the owned process; refusing to stop it." }
}
Remove-Item -LiteralPath $statePath
Write-Output 'Owned demo processes stopped. Database containers and volumes were not removed.'
