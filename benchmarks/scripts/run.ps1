param(
 [Parameter(Mandatory=$true)][ValidateSet('smoke','load','contention','duplicate')][string]$Mode,
 [Parameter(Mandatory=$true)][int]$Vus,
 [Parameter(Mandatory=$true)][int]$Iterations,
 [Parameter(Mandatory=$true)][int]$Stock,
 [Parameter(Mandatory=$true)][ValidatePattern('^[a-zA-Z0-9_-]+$')][string]$Name
)
$ErrorActionPreference='Stop'
if ($Vus -lt 1 -or $Vus -gt 200 -or $Iterations -lt 1) { throw 'invalid load' }
$root=Resolve-Path (Join-Path $PSScriptRoot '../..')
Set-Location $root
$jdk=(Get-ChildItem '.local/jdk21' -Directory | Select-Object -First 1 -ExpandProperty FullName)
if (!$jdk) { $jdk=$env:JAVA_HOME }
$driver=$env:MYSQL_CONNECTOR_JAR
if (!$driver) { throw 'Set MYSQL_CONNECTOR_JAR to MySQL Connector/J' }
$cp="benchmarks/results/classes;$driver"
& "$jdk/bin/javac.exe" -encoding UTF-8 -d benchmarks/results/classes benchmarks/scripts/PerfData.java
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$dir="benchmarks/results/$Name"
if (Test-Path "$dir/manifest.properties") { throw 'run exists' }
$users=if ($Mode -eq 'duplicate') {1} else {$Vus*$Iterations}
if (($Mode -eq 'smoke' -or $Mode -eq 'load') -and $Stock -le $users) { throw 'stock must exceed maximum attempts' }
& "$jdk/bin/java.exe" -cp $cp PerfData prepare $dir $users $Stock
if ($LASTEXITCODE -ne 0) {exit $LASTEXITCODE}
docker run --rm --network pulsepass-phase22-perf_default -v "${root}/benchmarks/k6:/scripts:ro" -v "${root}/${dir}:/results" -e DATA_FILE=/results/data.json -e BASE_URL=http://app:8080 -e "VUS=$Vus" -e "ITERATIONS=$Iterations" -e "MODE=$Mode" grafana/k6:1.3.0 run /scripts/purchase.js *> "$dir/k6.log"
$k6exit=$LASTEXITCODE
"k6_exit=$k6exit" | Set-Content "$dir/exit.txt"
if (!(Test-Path "$dir/summary.json")) { throw "Missing summary; retain data for audit (k6 exit $k6exit)" }
$summary=Get-Content -Raw "$dir/summary.json" | ConvertFrom-Json
function count($name) { $metric=$summary.metrics.$name; if ($null -eq $metric) {return 0}; return [int]$metric.values.count }
$categories=@('purchase_success','purchase_sold_out','purchase_duplicate','purchase_other_business','purchase_http_5xx','purchase_network_error','purchase_timeout','purchase_unexpected')
$classifications=0
foreach ($category in $categories) { $classifications += count $category }
$requests=count 'http_reqs'
if ($requests -ne $Vus*$Iterations -or $classifications -ne $requests) { $k6exit=1; Write-Warning "Request/classification count mismatch: requests=$requests classified=$classifications expected=$($Vus*$Iterations)" }
$success=count 'purchase_success'
$unknown=(count 'purchase_timeout')+(count 'purchase_network_error')+(count 'purchase_http_5xx')+(count 'purchase_unexpected')
& "$jdk/bin/java.exe" -cp $cp PerfData audit $dir $success $unknown
$audit=$LASTEXITCODE
Write-Output "RUN name=$Name mode=$Mode vus=$Vus iterations=$Iterations k6_exit=$k6exit audit_exit=$audit"
if ($k6exit -ne 0 -or $audit -ne 0) {exit 1}
