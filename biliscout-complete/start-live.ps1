$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    if (-not (Test-Path .env)) { throw 'Copy .env.example to .env and configure the service first.' }
    docker compose up --build -d
    if ($LASTEXITCODE -ne 0) { throw 'Docker Compose could not start BiliScout.' }
} finally {
    Pop-Location
}
