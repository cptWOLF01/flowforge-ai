# Use only with a disposable forgecheck project. Tests interrupt its database and workers.
$ErrorActionPreference = 'Stop'
$before = $env:FORGE_TEST_LAB
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $env:FORGE_TEST_LAB = '1'
    $cluster = @('compose','-p','forgecheck','-f','docker-compose.yml','-f','infrastructure/isolated.yml')
    docker @cluster up --build -d --wait --wait-timeout 210
    if ($LASTEXITCODE) { throw 'Cluster startup failed' }
    docker @cluster exec -T web nginx -s reload
    if ($LASTEXITCODE) { throw 'Reverse proxy reload failed' }
    Start-Sleep -Seconds 2
    foreach ($test in 'limits','session','smoke','distributed','low-load','benchmark','restart') {
        Write-Output "Running $test"
        node "tests/$test.mjs"
        if ($LASTEXITCODE) { throw "$test failed" }
    }
    Get-Content -Raw scripts/verify-restore.sh | docker @cluster exec -T db sh
    if ($LASTEXITCODE) { throw 'Restore failed' }
    foreach ($scenario in 'k6-demo', 'load') {
        docker run --rm --network forgecheck_private --mount "type=bind,source=$PWD/tests,target=/checks,readonly" grafana/k6:1.3.0 run --quiet -e FORGE_TEST_LAB=1 "/checks/$scenario.js"
        if ($LASTEXITCODE) { throw "$scenario failed" }
    }
    # Give the browsers a fresh ingress budget after the API and load clients.
    docker @cluster restart web
    if ($LASTEXITCODE) { throw 'Browser ingress restart failed' }
    Start-Sleep -Seconds 2
    Push-Location frontend
    try {
        npm.cmd run e2e
        if ($LASTEXITCODE) { throw 'Browser tests failed' }
    } finally { Pop-Location }
} finally {
    $env:FORGE_TEST_LAB = $before
    Pop-Location
}
