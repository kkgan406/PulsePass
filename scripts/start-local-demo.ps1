param([string]$MavenSettings = '')
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$local = Join-Path $root '.local'
$manifest = Join-Path $local 'phase534-processes.json'
if (!(Test-Path -LiteralPath (Join-Path $local 'phase534-demo.json'))) { throw 'Create the isolated demo fixture first.' }
if (Test-Path -LiteralPath $manifest) { throw 'Demo process manifest exists; stop or inspect the existing run first.' }
if (Test-Path Env:PULSEPASS_LLM_API_KEY) { throw 'Remove any existing model API key from this shell before starting the local-only demo.' }
foreach($name in @('SPRING_DATASOURCE_URL','SPRING_APPLICATION_JSON','SPRING_CONFIG_LOCATION','SPRING_CONFIG_ADDITIONAL_LOCATION','SPRING_PROFILES_ACTIVE','JAVA_TOOL_OPTIONS','JDK_JAVA_OPTIONS','_JAVA_OPTIONS','MAVEN_OPTS','MAVEN_ARGS')) {
    if (Test-Path "Env:$name") { throw "Remove $name from this shell before starting the isolated demo." }
}
if (!(Test-Path -LiteralPath (Join-Path $root '.env')) -or !(Test-Path -LiteralPath (Join-Path $local 'phase5-readonly.json'))) { throw 'Missing ignored test database or read-only credentials.' }
if ((& docker port pulsepass-phase11-test-mysql-1 3306/tcp) -ne '127.0.0.1:3308' -or $LASTEXITCODE -ne 0) { throw 'Expected isolated MySQL mapping 127.0.0.1:3308 is unavailable.' }
if ($MavenSettings -and !(Test-Path -LiteralPath $MavenSettings)) { throw 'Maven settings file not found.' }
foreach ($port in @(18080,18081,5173)) {
    $tcp = [Net.Sockets.TcpClient]::new()
    try { $task=$tcp.ConnectAsync('127.0.0.1',$port); if ($task.Wait(300) -and $tcp.Connected) { throw "Port $port is already in use." } }
    catch [AggregateException] { }
    finally { $tcp.Dispose() }
}
$db=Get-Content -LiteralPath (Join-Path $root '.env') | ConvertFrom-StringData
$ro=Get-Content -LiteralPath (Join-Path $local 'phase5-readonly.json') -Raw | ConvertFrom-Json
if (!$db.MYSQL_USER -or !$db.MYSQL_PASSWORD -or !$ro.username -or !$ro.password) { throw 'Test database credentials are incomplete.' }
$vars=@{ DB_URL='jdbc:mysql://127.0.0.1:3308/pulsepass_test'; DB_USERNAME=$db.MYSQL_USER; DB_PASSWORD=$db.MYSQL_PASSWORD; SERVER_ADDRESS='127.0.0.1'; SERVER_PORT='18080'; PULSEPASS_AGENT_READONLY_URL='jdbc:mysql://127.0.0.1:3308/pulsepass_test'; PULSEPASS_AGENT_READONLY_USERNAME=$ro.username; PULSEPASS_AGENT_READONLY_PASSWORD=$ro.password; PULSEPASS_AGENT_API_ENABLED='true'; PULSEPASS_AGENT_API_MODE='LOCAL_DEMO'; PULSEPASS_LLM_ENABLED='true'; PULSEPASS_LLM_BASE_URL='http://127.0.0.1:18081'; PULSEPASS_LLM_MODEL='local-stub'; PULSEPASS_LLM_API_KEY='local-demo-placeholder-534'; PULSEPASS_PROXY_TARGET='http://127.0.0.1:18080'; PULSEPASS_DEMO_MAVEN_SETTINGS=$MavenSettings }
$prior=@{}; foreach($key in $vars.Keys) { $prior[$key]=[Environment]::GetEnvironmentVariable($key,'Process'); [Environment]::SetEnvironmentVariable($key,[string]$vars[$key],'Process') }
$entries=@(); $pwsh=(Get-Command pwsh).Source; $runId=[Guid]::NewGuid().ToString('N').Substring(0,12)
try {
    $specs=@(
        @{name='stub'; dir=(Join-Path $root 'frontend'); code='node tools/local-agent-stub.mjs'},
        @{name='frontend'; dir=(Join-Path $root 'frontend'); code='npm run dev -- --port 5173 --strictPort'},
        @{name='backend'; dir=(Join-Path $root 'backend'); code='if ($env:PULSEPASS_DEMO_MAVEN_SETTINGS) { & .\mvnw.cmd -B -ntp -o -gs $env:PULSEPASS_DEMO_MAVEN_SETTINGS spring-boot:run } else { & .\mvnw.cmd -B -ntp -o spring-boot:run }'}
    )
    foreach($spec in $specs) {
        $scriptPath=Join-Path $local ("phase534-"+$spec.name+'.ps1')
        Set-Content -LiteralPath $scriptPath -Value $spec.code -Encoding utf8NoBOM
        $outName="phase534-$runId-$($spec.name).log"; $errorName="phase534-$runId-$($spec.name)-error.log"
        $proc=Start-Process -FilePath $pwsh -ArgumentList @('-NoProfile','-File',('"'+$scriptPath+'"')) -WorkingDirectory $spec.dir -RedirectStandardOutput (Join-Path $local $outName) -RedirectStandardError (Join-Path $local $errorName) -WindowStyle Hidden -PassThru
        $entries+=@{pid=$proc.Id;startedUtcTicks=$proc.StartTime.ToUniversalTime().Ticks;name=$spec.name;log=$outName}
        ConvertTo-Json -InputObject @($entries) | Set-Content -LiteralPath $manifest -Encoding utf8NoBOM
    }
    $ready=$false
    for($attempt=0;$attempt -lt 60;$attempt++) {
        $portsReady=$true
        foreach($port in @(18080,18081,5173)) {
            $tcp=[Net.Sockets.TcpClient]::new()
            try { $pending=$tcp.ConnectAsync('127.0.0.1',$port); if (!$pending.Wait(300) -or !$tcp.Connected) { $portsReady=$false } }
            catch { $portsReady=$false }
            finally { $tcp.Dispose() }
        }
        if ($portsReady) { $ready=$true; break }
        foreach($entry in $entries) { if (!(Get-Process -Id $entry.pid -ErrorAction SilentlyContinue)) { throw "Demo process $($entry.name) exited; inspect its local log." } }
        Start-Sleep -Seconds 1
    }
    if (!$ready) { throw 'Demo ports did not become ready within 60 seconds; inspect ignored local logs.' }
    Write-Output 'Owned demo ports are listening. Open http://127.0.0.1:5173/; inspect local logs if HTTP fails.'
} catch {
    if (Test-Path -LiteralPath $manifest) { & (Join-Path $PSScriptRoot 'stop-local-demo.ps1') }
    throw
} finally { foreach($key in $vars.Keys) { [Environment]::SetEnvironmentVariable($key,$prior[$key],'Process') } }
