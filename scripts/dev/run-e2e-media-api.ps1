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
# It serves `npm run e2e:workspace`, so the inventory intake is on and the direct create off, as after turn-on
# (property-create intake A-11): the inventory-intake project runs behind the photo projects.
#
# Needs: Docker, a local PostgreSQL and the env vars of .env.example in this shell (as for the plain dev run), the two
# E2E seeds run against that database. Usage: .\scripts\dev\run-e2e-media-api.ps1   (Ctrl+C stops it and cleans up)
$ErrorActionPreference = 'Stop'

Set-Location (Join-Path $PSScriptRoot '..\..')
$compose = 'docker/media-processor/compose.dev.yaml'
$processorVersion = if ($env:SURVEY_MEDIA_PROCESSOR_VERSION) { $env:SURVEY_MEDIA_PROCESSOR_VERSION } else { 'dev-8.16.1' }

$root = Join-Path ([System.IO.Path]::GetTempPath()) ('sunvibe-e2e-media.' + [System.Guid]::NewGuid().ToString('N'))
$store = Join-Path $root 'store'
$spool = Join-Path $root 'spool'
$listingStore = Join-Path $root 'listing-store'
$listingSpool = Join-Path $root 'listing-spool'
New-Item -ItemType Directory -Path $store, $spool, $listingStore, $listingSpool -Force | Out-Null

try {
    Write-Host "survey-media e2e: profile dev, store root $store, processor $processorVersion on 127.0.0.1:7300 (survey) and 127.0.0.1:7301 (listing photos)"
    docker compose -f $compose up --build -d
    if ($LASTEXITCODE -ne 0) { throw 'the dev processing containers did not start' }

    $arguments = @(
        '--spring.profiles.active=dev',
        '--app.property.intake.enabled=true',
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
        "--app.listing.media.processor.version=$processorVersion"
    ) -join ' '
    & .\gradlew.bat :app:bootRun "--args=$arguments"
}
finally {
    # Compose reports on stderr; under 'Stop' Windows PowerShell 5.1 ends the script on it, before the store is deleted (SV-137)
    $ErrorActionPreference = 'Continue'
    docker compose -f $compose down 2>$null | Out-Null
    Remove-Item -Recurse -Force $root -ErrorAction SilentlyContinue
    Write-Host "survey-media e2e: stopped; store root $root deleted"
}
