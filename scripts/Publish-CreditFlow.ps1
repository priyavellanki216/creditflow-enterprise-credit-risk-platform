param([switch]$Verify)
# Run explicitly from the release checkout after GitHub CLI sign-in.
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)
$owner = 'priyavellanki216'
$name = 'creditflow-enterprise-credit-risk-platform'
$repo = "$owner/$name"
$url = "https://github.com/$repo.git"
$description = 'Enterprise credit risk decisioning platform built with Java 21, Spring Boot, Angular, PostgreSQL, Redis, AWS integration patterns, explainable credit policies, automated testing and infrastructure as code.'
function Assert-CommandSucceeded {
    if ($LASTEXITCODE -ne 0) { throw 'Command failed. Review the message above.' }
}
$login = gh api user --jq '.login'
Assert-CommandSucceeded
if ($login -ne $owner) { throw "Wrong active GitHub login. Expected $owner." }
$dirty = git status --porcelain
Assert-CommandSucceeded
if ($dirty -or (git branch --show-current) -ne 'main') { throw 'Use a clean main checkout.' }
if ((git remote get-url origin) -ne $url -or (git remote get-url --push origin) -ne $url) { throw 'Unexpected origin address.' }
$owned = gh api --paginate 'user/repos?affiliation=owner&visibility=all&per_page=100' --jq '.[].full_name'
Assert-CommandSucceeded
if ($owned -notcontains $repo) {
    gh repo create $repo --public --description $description
    Assert-CommandSucceeded
}
$details = gh api "repos/$repo" | ConvertFrom-Json
Assert-CommandSucceeded
if ($details.full_name -ne $repo -or $details.visibility -ne 'public' -or !$details.permissions.push) {
    throw 'Verify public visibility and write access. No existing private project will be made public automatically.'
}
$refs = git ls-remote --heads origin
Assert-CommandSucceeded
if ($refs) {
    if (!($refs -match 'refs/heads/main$')) { throw 'Existing branches require review.' }
    git fetch origin main
    Assert-CommandSucceeded
    git merge-base --is-ancestor FETCH_HEAD HEAD
    Assert-CommandSucceeded
}
git push --set-upstream origin main
Assert-CommandSucceeded
$expected = git rev-parse HEAD
Assert-CommandSucceeded
$remote = git ls-remote origin refs/heads/main
Assert-CommandSucceeded
if (($remote -split '\s+')[0] -ne $expected) { throw 'Remote SHA mismatch.' }
$destination = Join-Path $env:TEMP ("creditflow-" + [guid]::NewGuid().ToString('N'))
git clone --branch main $url $destination
Assert-CommandSucceeded
Set-Location $destination
if ((git rev-parse HEAD) -ne $expected) { throw 'Cloned SHA mismatch.' }
git remote -v
git branch --show-current
git log -5 --oneline
git status
Write-Host "Verified remote SHA $expected. Fresh checkout at $destination"
if ($Verify) {
    powershell.exe -NoProfile -File (Join-Path $destination 'scripts\Verify-FreshCheckout.ps1')
    Assert-CommandSucceeded
}
