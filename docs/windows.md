# Windows 10 setup and publication

These instructions target an x64 development PC. Cloud installation changes nothing on Windows. The setup commands were not run on Windows. PowerShell 7.4.19 on Linux parsed both project scripts and executed the environment generator. Use synthetic records only.

## 1. Check the host

Open PowerShell as administrator. Check [Docker's Windows requirements](https://docs.docker.com/desktop/setup/install/windows-install/) and your Windows servicing status before installing. The documented Windows 10 WSL option lists Enterprise, Pro or Education 22H2 build 19045. Docker restricts support to Windows releases within Microsoft servicing. Do not assume your Windows 10 edition is supported. Use a supported Windows system or a separate Docker-capable Linux development machine if the checks fail. Enable hardware virtualization in firmware.

~~~powershell
Get-ComputerInfo | Select-Object WindowsProductName,OsBuildNumber,OsArchitecture
winget --version
wsl --status
~~~

If WinGet is missing, install App Installer from Microsoft Store. If WSL is absent run the following and reboot. See [Microsoft WSL installation](https://learn.microsoft.com/windows/wsl/install).

~~~powershell
wsl --install
~~~

Finish the Linux user setup if prompted. Update WSL, then use the following commands with WinGet. Confirm the publisher and installer prompts. AWS CLI is optional.

~~~powershell
wsl --update
wsl --set-default-version 2
wsl --version
winget install --exact --id EclipseAdoptium.Temurin.21.JDK
winget install --exact --id Git.Git
winget install --exact --id GitHub.cli
winget install --exact --id Microsoft.VisualStudioCode
winget install --exact --id Docker.DockerDesktop
winget install --exact --id Hashicorp.Terraform
winget install --exact --id Python.Python.3.12
winget install --exact --id Amazon.AWSCLI
~~~

Install Node 22.19.0 with npm for parity with CI. Skip this step if a compatible Node 22 or 24 is already installed. Verify the installer with its published checksum.

~~~powershell
$ErrorActionPreference = 'Stop'
$base = 'https://nodejs.org/dist/v22.19.0'
$file = 'node-v22.19.0-x64.msi'
$msi = Join-Path $env:TEMP $file
Invoke-WebRequest "$base/$file" -OutFile $msi -UseBasicParsing
$checks = (Invoke-WebRequest "$base/SHASUMS256.txt" -UseBasicParsing).Content
$line = $checks -split "\n" | Where-Object { $_.Trim().EndsWith("  $file") }
if (!$line -or (Get-FileHash $msi -Algorithm SHA256).Hash -ne ($line -split '\s+')[0]) { throw 'Node checksum mismatch' }
Start-Process msiexec.exe -ArgumentList "/i ""$msi""" -Wait
~~~

Install Maven in your user directory. Open a **new normal PowerShell** first, so Java and Git are on PATH.

~~~powershell
$ErrorActionPreference='Stop'
$tools = Join-Path $HOME 'Tools'
New-Item -ItemType Directory -Path $tools -Force | Out-Null
$zip = Join-Path $env:TEMP 'apache-maven-3.9.9-bin.zip'
$uri = 'https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.9/apache-maven-3.9.9-bin.zip'
Invoke-WebRequest $uri -OutFile $zip -UseBasicParsing
$expected = '8beac8d11ef208f1e2a8df0682b9448a9a363d2ad13ca74af43705549e72e74c9378823bf689287801cbbfc2f6ea9596201d19ccacfdfb682ee8a2ff4c4418ba'
if ((Get-FileHash $zip -Algorithm SHA512).Hash -ne $expected) { throw 'Maven checksum mismatch' }
Expand-Archive $zip -DestinationPath $tools -Force
$bin = Join-Path $tools 'apache-maven-3.9.9\bin'
$userPath = [Environment]::GetEnvironmentVariable('Path','User')
if (($userPath -split ';') -notcontains $bin) { [Environment]::SetEnvironmentVariable('Path',"$bin;$userPath",'User') }
$env:Path = "$bin;$env:Path"
$env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent (Get-Command javac.exe).Source)
[Environment]::SetEnvironmentVariable('JAVA_HOME',$env:JAVA_HOME,'User')
java -version
javac -version
mvn.cmd --version
node --version
npm.cmd --version
git --version
gh --version
terraform version
aws --version
code.cmd --version
py -3.12 --version
~~~

Confirm Maven uses Java 21. Start Docker Desktop from the Start menu, use Linux containers and the WSL 2 backend, and wait for the engine.

~~~powershell
docker version
docker compose version
docker info --format '{{.OSType}}'
~~~

## 2. Get the source

Choose **one** option. Before publication use the archive. Move the downloaded file into Downloads with its original filename. Extract to a new directory. The ZIP contains a Git repository including the hidden .git directory.

~~~powershell
$name = 'creditflow-enterprise-credit-risk-platform'
$parent = Join-Path $HOME 'source'
New-Item -ItemType Directory -Force -Path $parent | Out-Null
Expand-Archive (Join-Path $HOME 'Downloads\CreditFlow-release.zip') -DestinationPath $parent
Set-Location (Join-Path $parent $name)
git status
git remote -v
code.cmd .
~~~

After publication, for a separate fresh checkout use the following.

~~~powershell
$dir = Join-Path $HOME ('source\creditflow-' + [guid]::NewGuid().ToString('N'))
git clone https://github.com/priyavelli216/creditflow-enterprise-credit-risk-platform.git $dir
if ($LASTEXITCODE -ne 0) { throw 'Clone failed. Check the owner, repository and account access.' }
Set-Location $dir
git remote -v
git branch --show-current
git log -5 --oneline
git status
~~~

## 3. Start the full stack and run the checks

Run from the repository root in each checkout. Inspect the scripts first. If a trusted downloaded file is blocked by Windows, review it before unblocking that specific file. Do not change machine-wide execution policy.

~~~powershell
if (!(Test-Path .env)) { .\scripts\New-LocalEnvironment.ps1 }
git check-ignore .env
docker compose config --quiet
docker compose up -d --build
docker compose ps
docker compose exec -T postgres pg_isready -U credit
docker compose exec -T redis redis-cli ping
curl.exe --retry 60 --retry-delay 3 --retry-all-errors -fsS http://127.0.0.1:8088/actuator/health
docker compose exec -T postgres psql -U credit -d credit -c 'select version,success from flyway_schema_history'
py -3.12 bench\smoke.py
Start-Process 'http://127.0.0.1:8088'
mvn.cmd -B verify
Push-Location web
npm.cmd ci
npx.cmd ng version
npm.cmd test
npm.cmd run build
Pop-Location
terraform -chdir=infra fmt -check
terraform -chdir=infra init -backend=false
terraform -chdir=infra validate
~~~

Check for a successful exit at every step. The tests use a separate Testcontainers database by default. Do not point TEST_DB_URL at a real database. For the browser check, keep policy v1 unchanged and run the following.

~~~powershell
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install playwright
.\.venv\Scripts\python.exe -m playwright install chromium
.\.venv\Scripts\python.exe bench\browser.py
docker compose logs --tail=60
docker compose down
~~~

Keep .env with the PostgreSQL volume. Regenerating its password will not update an existing volume. Avoid sharing logs containing identifiers. If a second checkout uses the same Compose project name, assign a different $env:COMPOSE_PROJECT_NAME before starting it to ensure fresh volumes. Stop the first stack to free ports.

## 4. Native Java and Angular development

After stopping the full stack, run the database and Redis on loopback only. The backend terminal must be at the repository root. These commands load only values created by the generator.

~~~powershell
docker compose -f compose.yaml -f compose.dev.yaml up -d postgres redis
Get-Content .env | ForEach-Object {
    if ($_ -match '^(DB_PASSWORD|INTERNAL_KEY|JWT_SECRET)=([0-9A-F]{64})$') {
        [Environment]::SetEnvironmentVariable($Matches[1],$Matches[2],'Process')
    }
}
$env:DB_USER='credit'
$env:DB_URL='jdbc:postgresql://127.0.0.1:5432/credit'
$env:REDIS_HOST='127.0.0.1'
$env:SERVICE='all'
mvn.cmd -DskipTests package
java -jar target\creditflow-1.0.0.jar
~~~

In a second terminal at the same repository root run the following. Angular proxies /auth and /api to port 8080.

~~~powershell
Set-Location web
npm.cmd ci
npm.cmd start
~~~

Open http://localhost:4200. Stop both foreground servers with Ctrl+C. In the first terminal run the following.

~~~powershell
docker compose -f compose.yaml -f compose.dev.yaml down
~~~

## 5. Publish and independently check

Only run this section when ready to make the source and history public under the specified owner. Confirm the GitHub account before sign-in. No password or token belongs in chat. The helper checks ownership, origin, visibility and write access, avoids force pushes and never converts an existing private repository to public. If lookup or creation fails, inspect the error before retrying.

~~~powershell
gh auth login --hostname github.com --git-protocol https --web --scopes workflow
gh auth setup-git
gh api user --jq .login
git status --short
.\scripts\Publish-CreditFlow.ps1 -Verify
~~~

With -Verify the helper checks remote main, creates a fresh clone in a temporary directory and invokes scripts/Verify-FreshCheckout.ps1 in a subprocess. It requires the tools in section 1, a running Linux container engine, Python 3.12, free port 8088 and permission to run reviewed scripts. The checks compile both applications, run tests and migrations, start Compose, test Redis and HTTP, exercise all three dashboard roles and run Terraform validation. They create a separate random Compose project. Cleanup removes only that project's containers and test volumes, including its synthetic data. The checkout and screenshots in bench/local remain. Do not reuse the generated environment for real financial information.

If publishing succeeds but verification fails, preserve the console output. Start with a new clone using section 2 and run the following at its root.

~~~powershell
powershell.exe -NoProfile -File .\scripts\Verify-FreshCheckout.ps1
~~~

Omit -Verify only to stop after the remote SHA and clone checks. GitHub CLI needs permission to write the workflow file. The publisher deliberately stops before pushing if the account, existing visibility or branch history is unexpected. If a public lookup returns 404, verify the signed-in owner using the command above. Never paste a token into a script or chat.
