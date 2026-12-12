param(
    [ValidateSet('SMOKE', 'FORMAL')][string]$Mode = 'SMOKE',
    [int]$Vus = 0,
    [int]$TicketsPerPhase = 0,
    [string]$MavenRepository = ''
)
$ErrorActionPreference = 'Stop'
$loadRepoRoot = Split-Path -Parent $PSScriptRoot
$loadOutput = Join-Path $loadRepoRoot '.local/evidence/purchase-load'
$mavenArgs = @('-B', '-ntp', '-f', (Join-Path $loadRepoRoot 'backend/pom.xml'),
    '-Ppurchase-load', '-Dtest=PurchaseLoadOptionsTest',
    "-Dload.mode=$($Mode.ToUpperInvariant())", "-Dload.output=$loadOutput", 'verify')
if ($Vus -ne 0) { $mavenArgs += "-Dload.vus=$Vus" }
if ($TicketsPerPhase -ne 0) { $mavenArgs += "-Dload.tickets-per-phase=$TicketsPerPhase" }
if ($MavenRepository) { $mavenArgs += "-Dmaven.repo.local=$MavenRepository" }
& mvn @mavenArgs
if ($LASTEXITCODE -ne 0) { throw 'Isolated purchase load did not pass; inspect the archived run and Maven reports.' }
