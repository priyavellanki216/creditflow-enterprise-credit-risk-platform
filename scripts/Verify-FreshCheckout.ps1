# Only run on a newly cloned checkout. All test volumes use a unique project.
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)
function Assert-ReleaseStep {
    if ($LASTEXITCODE -ne 0) { throw "Verification failed with exit $LASTEXITCODE" }
}
foreach ($path in '.env','target','web/node_modules','web/dist','.venv') {
    if (Test-Path $path) { throw "Expected a fresh clone. Found $path." }
}
git remote -v
git branch --show-current
git log -5 --oneline
$dirty = git status --porcelain
Assert-ReleaseStep
if ($dirty) { throw 'Uncommitted changes in checkout.' }
docker info --format '{{.OSType}}'
Assert-ReleaseStep
$project = 'cfcheck' + [guid]::NewGuid().ToString('N')
$created = $false
try {
    # Isolate the test from database and Compose variables in the caller's shell.
    foreach ($key in 'DB_PASSWORD','JWT_SECRET','INTERNAL_KEY','TEST_DB_URL','QUEUE_URL','AUDIT_BUCKET','PROFILE_URL','RISK_URL','COMPOSE_FILE','COMPOSE_PROFILES','COMPOSE_ENV_FILES','PORT','CHROMIUM_PATH','CHROMIUM_ARGS') {
        [Environment]::SetEnvironmentVariable($key,$null,'Process')
    }
    & .\scripts\New-LocalEnvironment.ps1
    mvn.cmd -B -ntp verify
    Assert-ReleaseStep
    Push-Location web
    try {
        npm.cmd ci
        Assert-ReleaseStep
        npm.cmd test
        Assert-ReleaseStep
        npm.cmd run build
        Assert-ReleaseStep
    } finally { Pop-Location }
    $env:COMPOSE_PROJECT_NAME = $project
    docker compose config --quiet
    Assert-ReleaseStep
    $created = $true
    docker compose up -d --build
    Assert-ReleaseStep
    curl.exe --retry 60 --retry-delay 3 --retry-all-errors -fsS http://127.0.0.1:8088/actuator/health
    Assert-ReleaseStep
    docker compose exec -T postgres psql -U credit -d credit -c 'select version,success from flyway_schema_history'
    Assert-ReleaseStep
    docker compose exec -T redis redis-cli ping
    Assert-ReleaseStep
    py -3.12 bench\smoke.py
    Assert-ReleaseStep
    py -3.12 -m venv .venv
    Assert-ReleaseStep
    $python = '.\.venv\Scripts\python.exe'
    & $python -m pip install playwright==1.55.0
    Assert-ReleaseStep
    & $python -m playwright install chromium
    Assert-ReleaseStep
    $env:CREDITFLOW_TEST_FIXTURE = 'compose'
    & $python bench\browser.py
    Assert-ReleaseStep
    terraform -chdir=infra fmt -check
    Assert-ReleaseStep
    terraform -chdir=infra init -backend=false
    Assert-ReleaseStep
    terraform -chdir=infra validate
    Assert-ReleaseStep
} finally {
    if ($created) {
        docker compose --project-name $project down --volumes
        Assert-ReleaseStep
    }
}
Write-Host 'Fresh checkout verification passed.'
