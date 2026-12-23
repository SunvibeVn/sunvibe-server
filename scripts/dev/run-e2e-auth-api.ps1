# The local API for the auth E2E runs (auth-email-access plan Task A16, PD-9). DEV ONLY.
#
# Starts Mailpit (SMTP on 127.0.0.1:1025, its API and inbox on 127.0.0.1:8025) and the API on profile dev with the phone
# channel of the argument. In legacy-login the end date is set one day ahead. Everything the API logs also goes to
# build/e2e-auth-api.log, where the phone suites read the codes of the `log` SMS sender. It prints the mode and the paths,
# never a secret.
#
# Needs: Docker, a local PostgreSQL and the env vars of .env.example in this shell (as for the plain dev run), the E2E
# seeds run against that database.
# Usage: .\scripts\dev\run-e2e-auth-api.ps1 [off|legacy-login|on]   (default off; Ctrl+C stops it and cleans up)
param(
    [ValidateSet('off', 'legacy-login', 'on')]
    [string]$Mode = 'off'
)
$ErrorActionPreference = 'Stop'

Set-Location (Join-Path $PSScriptRoot '..\..')
$mailpit = 'sunvibe-e2e-mailpit'
$mailpitImage = 'axllent/mailpit:v1.35.1@sha256:1f1a10999bb1ff72519f4d2693b1e08d878dd90f3beeb6abb5ecf1889f960721'
$log = 'build/e2e-auth-api.log'
$settings = @{
    AUTH_PHONE_MODE = $Mode; SMS_PROVIDER = 'log'
    MAIL_HOST = 'localhost'; MAIL_PORT = '1025'; MAIL_SMTP_AUTH = 'false'; MAIL_STARTTLS = 'false'; MAIL_FROM = 'e2e@sunvibe.test'
}
if ($Mode -eq 'legacy-login') {
    $settings.AUTH_PHONE_LEGACY_LOGIN_UNTIL = (Get-Date).ToUniversalTime().AddDays(1).ToString("yyyy-MM-ddTHH:mm:ssZ")
}
# this script shares the environment of the window it runs in: the values of the caller come back at the end
$settingsBefore = @{}
foreach ($name in $settings.Keys) { $settingsBefore[$name] = [System.Environment]::GetEnvironmentVariable($name) }

# On Windows PowerShell 5.1 a redirected stderr line of a native program is an error record, and 'Stop' ends the script on
# it (SV-137): the functions that redirect stderr run with 'Continue'.
function Remove-Mailpit {
    $ErrorActionPreference = 'Continue'
    docker rm -f $mailpit 2>$null | Out-Null
}

# Shows what the API prints and writes it to the log as UTF-8, which the phone suites read (Tee-Object of 5.1 writes UTF-16).
function Start-Api {
    $ErrorActionPreference = 'Continue'
    $writer = New-Object System.IO.StreamWriter((Join-Path (Get-Location) $log), $false, (New-Object System.Text.UTF8Encoding($false)))
    $writer.AutoFlush = $true
    try {
        & .\gradlew.bat :app:bootRun '--args=--spring.profiles.active=dev' 2>&1 | ForEach-Object {
            $line = [string]$_
            $writer.WriteLine($line)
            Write-Host $line
        }
    }
    finally {
        $writer.Dispose()
    }
}

try {
    foreach ($name in $settings.Keys) { Set-Item "Env:$name" $settings[$name] }
    Remove-Mailpit
    docker run -d --rm --name $mailpit -p 127.0.0.1:1025:1025 -p 127.0.0.1:8025:8025 $mailpitImage | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Mailpit did not start' }

    New-Item -ItemType Directory -Path 'build' -Force | Out-Null
    Write-Host "auth e2e: profile dev, phone channel $Mode, Mailpit on 127.0.0.1:8025, log $log"
    Start-Api
}
finally {
    foreach ($name in $settings.Keys) { Set-Item "Env:$name" $settingsBefore[$name] }
    Remove-Mailpit
    Write-Host 'auth e2e: stopped; Mailpit removed'
}
