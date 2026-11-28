param([ValidateSet('create','delete')][string]$Action = 'create')
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$statePath = Join-Path $root '.local/phase534-demo.json'
$envFile = Join-Path $root '.env'
if (!(Test-Path -LiteralPath $envFile)) { throw 'Missing local .env; configure the isolated test database first.' }
if ((& git -C $root check-ignore .local/phase534-demo.json) -ne '.local/phase534-demo.json') { throw 'Local fixture state must be ignored by Git.' }
$db = Get-Content -LiteralPath $envFile | ConvertFrom-StringData
if (!$db.MYSQL_USER -or !$db.MYSQL_PASSWORD) { throw 'Missing local test database credentials.' }
$container = 'pulsepass-phase11-test-mysql-1'
if ((& docker port $container 3306/tcp) -ne '127.0.0.1:3308' -or $LASTEXITCODE -ne 0) { throw 'Expected isolated MySQL mapping 127.0.0.1:3308 is unavailable.' }
function Invoke-TestSql([string]$sql) {
    $out = $sql | & docker exec -i -e "MYSQL_PWD=$($db.MYSQL_PASSWORD)" $container mysql --default-character-set=utf8mb4 -N -B -u $db.MYSQL_USER pulsepass_test
    if ($LASTEXITCODE -ne 0) { throw 'Isolated fixture SQL failed; inspect the test database before retrying.' }
    return @($out)
}
$target = Invoke-TestSql "SELECT DATABASE(),@@port;"
if (($target -join '') -ne "pulsepass_test`t3306") { throw 'Unexpected database target.' }
if ($Action -eq 'create') {
    if (Test-Path -LiteralPath $statePath) { throw 'Fixture state already exists; inspect or delete it before creating another.' }
    $existing = Invoke-TestSql "SELECT COUNT(*) FROM orders WHERE created_at >= '2040-01-01 16:00:00' AND created_at < '2040-01-01 17:00:00';"
    if (($existing -join '') -ne '0') { throw 'Agent demonstration window is not empty.' }
    $tag = [Guid]::NewGuid().ToString('N').Substring(0,12)
    $previousPassword = [Environment]::GetEnvironmentVariable('PULSEPASS_DEMO_PASSWORD','Process')
    $password = if ($previousPassword) { $previousPassword } else { [Guid]::NewGuid().ToString('N') }
    if ($password -notmatch '^[A-Za-z0-9!_-]{16,64}$') { throw 'Optional demo password must contain 16–64 safe characters.' }
    $env:PULSEPASS_DEMO_PASSWORD = $password
    try { $hash = & python -c 'import bcrypt,os; print("{bcrypt}"+bcrypt.hashpw(os.environ["PULSEPASS_DEMO_PASSWORD"].encode(),bcrypt.gensalt()).decode())'; if ($LASTEXITCODE -ne 0) { throw 'Python bcrypt is required for this fixture.' } }
    finally { [Environment]::SetEnvironmentVariable('PULSEPASS_DEMO_PASSWORD',$previousPassword,'Process') }
    $hex = [Convert]::ToHexString([Text.Encoding]::UTF8.GetBytes('DEMO 演示 · PulsePass 现场之夜'))
    $sql = @"
START TRANSACTION;
INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3)); SET @admin=LAST_INSERT_ID();
INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (@admin,'p534a$tag','$hash','ADMIN');
INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3)); SET @user=LAST_INSERT_ID();
INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (@user,'p534u$tag','$hash','USER');
INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES (CONVERT(0x$hex USING utf8mb4),UTC_TIMESTAMP()+INTERVAL 30 DAY,UTC_TIMESTAMP()-INTERVAL 1 DAY,UTC_TIMESTAMP()+INTERVAL 7 DAY,'ON_SALE'); SET @activity=LAST_INSERT_ID();
INSERT INTO ticket_types(activity_id,name,price,status) VALUES (@activity,'DEMO Standard',128,'ON_SALE'); SET @ticket=LAST_INSERT_ID();
INSERT INTO inventories(ticket_type_id,total,available) VALUES (@ticket,3,3);
INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES ('DEMO Agent $tag','2041-01-03','2040-01-01','2040-12-31','ON_SALE'); SET @agentActivity=LAST_INSERT_ID();
INSERT INTO ticket_types(activity_id,name,price,status) VALUES (@agentActivity,'DEMO Evidence',1,'ON_SALE'); SET @agentTicket=LAST_INSERT_ID();
INSERT INTO inventories(ticket_type_id,total,available) VALUES (@agentTicket,1,0);
INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (@user,@agentActivity,@agentTicket,1,'CONFIRMED','2040-01-01 16:10:00');
SELECT @admin,@user,@activity,@ticket,@agentActivity,@agentTicket; COMMIT;
"@
    $rows = @(Invoke-TestSql $sql)
    $ids = ($rows[0] -split "`t")
    if ($ids.Count -ne 6 -or ($ids | Where-Object { $_ -notmatch '^\d+$' })) { throw 'Fixture identifiers were not returned; inspect isolated database.' }
    $state = @{ tag=$tag; adminId=[long]$ids[0]; userId=[long]$ids[1]; activityId=[long]$ids[2]; ticketId=[long]$ids[3]; agentActivityId=[long]$ids[4]; agentTicketId=[long]$ids[5]; adminUsername="p534a$tag"; userUsername="p534u$tag"; password=$password }
    $state | ConvertTo-Json | Set-Content -LiteralPath $statePath -Encoding utf8NoBOM
    Write-Output 'Created isolated demo fixture. Synthetic login details are in ignored .local/phase534-demo.json.'
} else {
    if (!(Test-Path -LiteralPath $statePath)) { throw 'No owned demo fixture state exists.' }
    $s = Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json
    if ($s.tag -notmatch '^[a-f0-9]{12}$' -or $s.adminUsername -ne "p534a$($s.tag)" -or $s.userUsername -ne "p534u$($s.tag)") { throw 'Invalid fixture ownership marker.' }
    foreach ($id in @($s.adminId,$s.userId,$s.activityId,$s.ticketId,$s.agentActivityId,$s.agentTicketId)) { if ("$id" -notmatch '^\d{1,18}$' -or $id -le 0) { throw 'Invalid fixture identifier.' } }
    $owned = Invoke-TestSql "SELECT COUNT(*) FROM user_credentials WHERE (user_id=$($s.adminId) AND username='$($s.adminUsername)') OR (user_id=$($s.userId) AND username='$($s.userUsername)');"
    if (($owned -join '') -ne '2') { throw 'Fixture ownership cannot be confirmed; refusing cleanup.' }
    $sql = "START TRANSACTION; DELETE FROM purchase_requests WHERE user_id=$($s.userId); DELETE FROM orders WHERE user_id=$($s.userId) AND activity_id IN ($($s.activityId),$($s.agentActivityId)); DELETE FROM inventories WHERE ticket_type_id IN ($($s.ticketId),$($s.agentTicketId)); DELETE FROM ticket_types WHERE (id=$($s.ticketId) AND activity_id=$($s.activityId)) OR (id=$($s.agentTicketId) AND activity_id=$($s.agentActivityId)); DELETE FROM activities WHERE id IN ($($s.activityId),$($s.agentActivityId)); DELETE FROM user_credentials WHERE user_id IN ($($s.adminId),$($s.userId)); DELETE FROM users WHERE id IN ($($s.adminId),$($s.userId)); COMMIT; SELECT (SELECT COUNT(*) FROM users WHERE id IN ($($s.adminId),$($s.userId))),(SELECT COUNT(*) FROM activities WHERE id IN ($($s.activityId),$($s.agentActivityId)));"
    $remaining = Invoke-TestSql $sql
    if (($remaining -join '') -ne "0`t0") { throw 'Fixture cleanup verification failed.' }
    Remove-Item -LiteralPath $statePath
    Write-Output 'Owned fixture removed; users and activities remaining: 0.'
}
