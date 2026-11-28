$ErrorActionPreference = 'Stop'

function New-Secret {
    $bytes = New-Object byte[] 16
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    -join ($bytes | ForEach-Object { $_.ToString('x2') })
}

function Get-EnvValue($name) {
    $line = Get-Content .env | Where-Object { $_ -match "^$name=" } | Select-Object -First 1
    if ($line) { ($line -split '=', 2)[1].Trim() } else { '' }
}

Push-Location $PSScriptRoot
try {
    Write-Host '[1/4] 检查 Docker' -ForegroundColor Cyan
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
        throw '没有找到 Docker。请先安装 Docker Desktop：https://www.docker.com/products/docker-desktop/'
    }
    cmd /c 'docker info >nul 2>&1'
    if ($LASTEXITCODE -ne 0) { throw 'Docker 没有运行。请先打开 Docker Desktop，等它启动完成后再运行本脚本。' }

    Write-Host '[2/4] 检查配置文件 .env' -ForegroundColor Cyan
    if (-not (Test-Path .env)) {
        # 首次运行：数据库密码自动生成，只留模型密钥给人填
        (Get-Content .env.example) |
            ForEach-Object { if ($_ -match '^(MYSQL_ROOT_PASSWORD|MYSQL_PASSWORD|VECTOR_DB_PASSWORD)=$') { $_ + (New-Secret) } else { $_ } } |
            Set-Content .env -Encoding ascii
        Write-Host '      已生成 .env，数据库密码已自动填好。'
    }
    if (-not (Get-EnvValue 'DEEPSEEK_API_KEY')) {
        Write-Host '      还没填 DEEPSEEK_API_KEY。现在打开记事本，填好后保存并关闭。' -ForegroundColor Yellow
        Start-Process notepad.exe -ArgumentList (Resolve-Path .env) -Wait
        if (-not (Get-EnvValue 'DEEPSEEK_API_KEY')) { throw 'DEEPSEEK_API_KEY 仍为空，无法进行真实采集。' }
    }
    $port = Get-EnvValue 'BILISCOUT_PORT'
    if (-not $port) { $port = '8080' }

    Write-Host '[3/4] 构建并启动（首次要下载镜像和依赖，约 5-15 分钟）' -ForegroundColor Cyan
    docker compose up --build -d
    if ($LASTEXITCODE -ne 0) { throw '启动失败。镜像下载超时的话，见部署指南里的「下载卡住」一节。' }

    Write-Host '[4/4] 等待服务就绪' -ForegroundColor Cyan
    $config = $null
    foreach ($i in 1..90) {
        try { $config = (Invoke-RestMethod "http://127.0.0.1:$port/api/config" -TimeoutSec 3).data; break }
        catch { Start-Sleep -Seconds 2 }
    }
    if (-not $config) { throw '3 分钟内服务没有起来。运行 docker compose logs app 查看原因。' }
    if ($config.demo -or -not $config.ready) { throw "服务起来了但不是真实采集模式（demo=$($config.demo) ready=$($config.ready)），请检查 .env。" }

    Write-Host ''
    Write-Host "启动成功：http://127.0.0.1:$port" -ForegroundColor Green
    Write-Host "给朋友用：另开一个窗口运行  cpolar http $port"
    Write-Host '停止服务：docker compose down      看日志：docker compose logs -f app'
} finally {
    Pop-Location
}
