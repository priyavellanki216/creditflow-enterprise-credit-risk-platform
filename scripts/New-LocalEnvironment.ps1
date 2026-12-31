$ErrorActionPreference = 'Stop'
$envPath = Join-Path (Split-Path -Parent $PSScriptRoot) '.env'
if (Test-Path -LiteralPath $envPath) { throw 'Existing .env preserved. Keep the password matching your database volume.' }
$random = [Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $lines = foreach ($key in 'DB_PASSWORD','JWT_SECRET','INTERNAL_KEY') {
        $bytes = New-Object byte[] 32
        $random.GetBytes($bytes)
        $key + '=' + [BitConverter]::ToString($bytes).Replace('-','')
    }
    New-Item -ItemType File -Path $envPath -ErrorAction Stop | Out-Null
    Set-Content -LiteralPath $envPath -Value $lines -Encoding Ascii
} finally {
    $random.Dispose()
}
Write-Host 'Created .env for local development. Keep this file private.'
