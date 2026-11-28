$ErrorActionPreference = 'Stop'
$root=Split-Path -Parent $PSScriptRoot
foreach($cmd in @('java','node','npm','docker','python','pwsh')) { if (!(Get-Command $cmd -ErrorAction SilentlyContinue)) { throw "Missing command: $cmd" } }
& java -version 2>&1 | Select-Object -First 1
& node --version
& npm --version
& docker version --format '{{.Server.Version}}'
if ($LASTEXITCODE -ne 0) { throw 'Docker Engine is unavailable.' }
& docker compose version
$health = & docker inspect --format '{{.State.Health.Status}}' pulsepass-phase11-test-mysql-1
if ($LASTEXITCODE -ne 0 -or $health -ne 'healthy') { throw 'Isolated test MySQL container is not healthy.' }
Write-Output "Isolated MySQL: $health"
if (!(Test-Path -LiteralPath (Join-Path $root 'backend/mvnw.cmd'))) { throw 'Maven Wrapper is unavailable.' }
Write-Output 'Check also: Java 21, isolated database credentials, read-only account and Python bcrypt.'
