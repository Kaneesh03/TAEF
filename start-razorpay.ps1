[CmdletBinding()]
param([switch]$Configure,[switch]$Check,[switch]$CheckSupabase,[switch]$ResetDemo)
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
if ($env:OS -ne 'Windows_NT') { throw 'This launcher requires Windows credentials protection.' }
$file = Join-Path $env:LOCALAPPDATA 'TAEF\razorpay-test.xml'
if (@($Configure,$Check,$CheckSupabase,$ResetDemo).Where({$_}).Count -gt 1) { throw 'Choose one launcher action.' }
if ($ResetDemo) {
    if ((Read-Host 'Stop the launcher first. Type ARCHIVE to archive both demo schemas and start fresh next launch') -cne 'ARCHIVE') {return}
    & node scripts/phase22.mjs --archive
    exit $LASTEXITCODE
}
if ($Configure) {
    $key = (Read-Host 'Razorpay Test Key ID (rzp_test_...)').Trim()
    if ($key -cnotmatch '^rzp_test_[A-Za-z0-9]+$') {throw 'Only Razorpay Test Mode keys are accepted.'}
    $secret = Read-Host 'Test Key Secret (hidden)' -AsSecureString
    if (!$secret.Length) {throw 'Missing Test Key Secret'}
    $hook = Read-Host 'Optional separate webhook secret (press Enter to skip)' -AsSecureString
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($file))
    [pscustomobject]@{Key=$key;Secret=$secret;Webhook=$hook} | Export-Clixml -LiteralPath $file
    Write-Host 'Test credentials saved for this Windows user. Run .\start-razorpay.ps1 to start.'
    return
}
if (!$CheckSupabase -and !$Check -and !(Test-Path -LiteralPath $file)) {throw 'Run .\start-razorpay.ps1 -Configure first.'}
& .\gradlew.bat :taef-server:build :taef-simulator:build baselineClasspath
if ($LASTEXITCODE -ne 0) {throw 'Java build failed'}
if ($CheckSupabase) {
    & node scripts/recovery-baseline.mjs 1 1 --nexa --cloud-check
    exit $LASTEXITCODE
}
if ($Check) {
    & node scripts/recovery-baseline.mjs 1 1 --nexa-test --fixture
    exit $LASTEXITCODE
}
$keys = Import-Clixml -LiteralPath $file
if ($keys.Key -cnotmatch '^rzp_test_[A-Za-z0-9]+$' -or !$keys.Secret.Length) {throw 'Reconfigure your Test Mode credentials.'}
$previous = @($env:RAZORPAY_KEY_ID,$env:RAZORPAY_KEY_SECRET,$env:RAZORPAY_WEBHOOK_SECRET)
try {
    $env:RAZORPAY_KEY_ID = $keys.Key
    $env:RAZORPAY_KEY_SECRET = [Net.NetworkCredential]::new('', $keys.Secret).Password
    $env:RAZORPAY_WEBHOOK_SECRET = if ($keys.Webhook.Length) { [Net.NetworkCredential]::new('', $keys.Webhook).Password } else { $null }
    & node scripts/recovery-baseline.mjs 1 1 --nexa --razorpay
    if ($LASTEXITCODE -ne 0) {throw 'Razorpay test launcher stopped with an error'}
} finally {
    $env:RAZORPAY_KEY_ID,$env:RAZORPAY_KEY_SECRET,$env:RAZORPAY_WEBHOOK_SECRET = $previous
}
