# The local API for the survey-media E2E run (survey-media spec 6.4, plan PD-5) and the listing photo E2E run
# (listing-publish E06-S11). DEV ONLY.
#
# No committed profile turns photo uploads on; this script passes the overrides on the bootRun command line:
# profile dev, uploads and processing on, the local store under a fresh temporary directory (created before the start
# and deleted on exit), the stub scanner and the dev processing container of docker/media-processor/compose.dev.yaml
# (published on 127.0.0.1:7300 only). It prints the store root and the profile, never a secret.
# Listing photo uploads and processing are on too (listing-publish E06-S12), with a local store and a spool of their own
# beside survey's in the same directory (a listing root inside survey's, or around it, stops the start-up), the stub
# scanner and a processing container of their own: the second service of the same compose file, listing-media-processor,
# published on 127.0.0.1:7301 only.
# Photo publication is on here and nowhere else (listing-publish E06-S14): the public copies of shown photos go to a local
# public store, one folder more in the same directory, and the API serves them at http://localhost:8091 to this machine.
# It serves `npm run e2e:workspace`, so the inventory intake is on and the direct create off, as after turn-on
# (property-create intake A-11): the inventory-intake project runs behind the photo projects.
# The API sends its mail to a Mailpit of this run (SMTP on 127.0.0.1:1025, its API and inbox on 127.0.0.1:8025), as
# run-e2e-auth-api does: there the notice an owner gets for a confirmation arrives (SV-161).
#
# E2E_PAPER_PATH=true also turns the paper path of an owner on (property-create paper-owner spec 4.8); without it that
# path is off, as after turn-on.
#
# Needs: Docker, a local PostgreSQL and the env vars of .env.example in this shell (as for the plain dev run), the two
# E2E seeds run against that database. Usage: .\scripts\dev\run-e2e-media-api.ps1   (Ctrl+C stops it and cleans up)
$ErrorActionPreference = 'Stop'

Set-Location (Join-Path $PSScriptRoot '..\..')
$compose = 'docker/media-processor/compose.dev.yaml'
$processorVersion = if ($env:SURVEY_MEDIA_PROCESSOR_VERSION) { $env:SURVEY_MEDIA_PROCESSOR_VERSION } else { 'dev-8.16.1' }
$paperPath = if ($env:E2E_PAPER_PATH) { $env:E2E_PAPER_PATH } else { 'false' }
if ($paperPath -cnotin 'true', 'false') { throw 'E2E_PAPER_PATH is true or false' }
$mailpit = 'sunvibe-e2e-mailpit'
$mailpitImage = 'axllent/mailpit:v1.35.1@sha256:1f1a10999bb1ff72519f4d2693b1e08d878dd90f3beeb6abb5ecf1889f960721'
$mail = @{ MAIL_HOST = 'localhost'; MAIL_PORT = '1025'; MAIL_SMTP_AUTH = 'false'; MAIL_STARTTLS = 'false'; MAIL_FROM = 'e2e@sunvibe.test' }
# this script shares the environment of the window it runs in: the values of the caller come back at the end
$mailBefore = @{}
foreach ($name in $mail.Keys) { $mailBefore[$name] = [System.Environment]::GetEnvironmentVariable($name) }

# On Windows PowerShell 5.1 a redirected stderr line of a native program is an error record, and 'Stop' ends the script on
# it (SV-137): this function runs with 'Continue'.
function Remove-Mailpit {
    $ErrorActionPreference = 'Continue'
    docker rm -f $mailpit 2>$null | Out-Null
}

$root = Join-Path ([System.IO.Path]::GetTempPath()) ('sunvibe-e2e-media.' + [System.Guid]::NewGuid().ToString('N'))
$store = Join-Path $root 'store'
$spool = Join-Path $root 'spool'
$listingStore = Join-Path $root 'listing-store'
$listingSpool = Join-Path $root 'listing-spool'
$listingPublic = Join-Path $root 'listing-public'
New-Item -ItemType Directory -Path $store, $spool, $listingStore, $listingSpool, $listingPublic -Force | Out-Null

try {
    Write-Host "survey-media e2e: profile dev, store root $store, processor $processorVersion on 127.0.0.1:7300 (survey) and 127.0.0.1:7301 (listing photos)"
    Write-Host 'survey-media e2e: photo publication on, the public copies of listing photos at http://localhost:8091'
    docker compose -f $compose up --build -d
    if ($LASTEXITCODE -ne 0) { throw 'the dev processing containers did not start' }

    foreach ($name in $mail.Keys) { Set-Item "Env:$name" $mail[$name] }
    Remove-Mailpit
    docker run -d --rm --name $mailpit -p 127.0.0.1:1025:1025 -p 127.0.0.1:8025:8025 $mailpitImage | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Mailpit did not start' }
    Write-Host 'survey-media e2e: Mailpit on 127.0.0.1:8025'

    $arguments = @(
        '--spring.profiles.active=dev',
        '--app.property.intake.enabled=true',
        "--app.property.intake.paper-path.enabled=$paperPath",
        '--app.property.direct-create.enabled=false',
        '--app.survey.media.upload-enabled=true',
        '--app.survey.checklist.submission-enabled=true',
        '--app.survey.media.processing-enabled=true',
        '--app.survey.media.store=local',
        "--app.survey.media.local.root=$store",
        "--app.survey.media.spool-dir=$spool",
        '--app.survey.media.scanner=stub',
        '--app.survey.media.processor.kind=isolated',
        '--app.survey.media.processor.host=127.0.0.1',
        '--app.survey.media.processor.port=7300',
        "--app.survey.media.processor.version=$processorVersion",
        '--app.listing.media.upload-enabled=true',
        '--app.listing.media.processing-enabled=true',
        '--app.listing.media.store=local',
        "--app.listing.media.local.root=$listingStore",
        "--app.listing.media.spool-dir=$listingSpool",
        '--app.listing.media.scanner=stub',
        '--app.listing.media.processor.kind=isolated',
        '--app.listing.media.processor.host=127.0.0.1',
        '--app.listing.media.processor.port=7301',
        "--app.listing.media.processor.version=$processorVersion",
        '--app.listing.public-media.publication-enabled=true',
        '--app.listing.public-media.store=local',
        "--app.listing.public-media.local.root=$listingPublic",
        '--app.listing.public-media.base-url=http://localhost:8091'
    ) -join ' '
    & .\gradlew.bat :app:bootRun "--args=$arguments"
}
finally {
    # Compose reports on stderr; under 'Stop' Windows PowerShell 5.1 ends the script on it, before the store is deleted (SV-137)
    $ErrorActionPreference = 'Continue'
    docker compose -f $compose down 2>$null | Out-Null
    Remove-Mailpit
    foreach ($name in $mail.Keys) { Set-Item "Env:$name" $mailBefore[$name] }
    Remove-Item -Recurse -Force $root -ErrorAction SilentlyContinue
    Write-Host "survey-media e2e: stopped; store root $root deleted"
}
