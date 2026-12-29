$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    if (!(Test-Path .local/tls/key.pem)) { & ./scripts/lab-tls.ps1 }
    New-Item -ItemType Directory -Force .local/projected | Out-Null
    $locked = @('compose','-p','forgelocked','-f','docker-compose.yml','-f','infrastructure/locked.yml')
    docker @locked up --build -d --wait --wait-timeout 210
    if ($LASTEXITCODE) { throw 'Locked profile startup failed' }
    if ((docker network inspect forgelocked_private -f '{{.Internal}}') -ne 'true') {
        throw 'Locked network must be internal'
    }
    foreach ($service in 'api','worker') {
        $id = docker @locked ps -q $service
        $policy = docker inspect -f '{{.Config.User}} {{.HostConfig.ReadonlyRootfs}} {{range $k,$v := .NetworkSettings.Networks}}{{$k}}{{end}}' $id
        if ($policy -ne '1000 true forgelocked_private') { throw "Unexpected $service isolation" }
    }
    docker @locked exec -T web sh -c 'wget -S -O /dev/null http://worker:8080/api/v1/auth/me 2>&1 | grep "HTTP/1.1 404"'
    if ($LASTEXITCODE) { throw 'Worker API exposed' }
    docker @locked exec -T web sh -c 'wget -S -O /dev/null http://api:8080/actuator/prometheus 2>&1 | grep "HTTP/1.1 401"'
    if ($LASTEXITCODE) { throw 'Metrics authentication check failed' }
    docker @locked exec -T web nginx -s reload
    if ($LASTEXITCODE) { throw 'Reverse proxy reload failed' }
    Start-Sleep -Seconds 2
    node tests/locked.mjs
    if ($LASTEXITCODE) { throw 'TLS policy checks failed' }
    Get-Content -Raw tests/permissions.sql | docker @locked exec -T db psql -U forge
    if ($LASTEXITCODE) { throw 'Database permission checks failed' }
} finally { Pop-Location }
