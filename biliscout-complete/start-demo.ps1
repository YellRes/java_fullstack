$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    Push-Location web
    try {
        if (-not (Test-Path node_modules/.bin/vue-tsc.cmd)) {
            npm.cmd ci --no-audit --no-fund
            if ($LASTEXITCODE -ne 0) { throw 'npm ci failed' }
        }
        npm.cmd run build
        if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed' }
    } finally {
        Pop-Location
    }
    .\mvnw.cmd -B -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }
    $env:SPRING_PROFILES_ACTIVE = 'demo'
    java -jar target/biliscout-0.0.1-SNAPSHOT.jar
    if ($LASTEXITCODE -ne 0) { throw 'BiliScout exited with an error' }
} finally {
    Pop-Location
}
