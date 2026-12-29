# Run after Maven verify. The scanner sees only the locked npm manifest and runtime SBOM.
param([switch]$Refresh, [switch]$LabImages)
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $root = Join-Path $PWD '.local/scan'
    $inputDir = Join-Path $root 'manifests'
    New-Item -ItemType Directory -Force "$root/anonymous","$root/db",$inputDir | Out-Null
    Copy-Item frontend/package-lock.json,frontend/package.json -Destination $inputDir
    $jar = [IO.Compression.ZipFile]::OpenRead((Resolve-Path backend/target/flowforge-1.0.0.jar))
    try {
        $libs = @{}
        foreach ($entry in $jar.Entries) {
            if ($entry.FullName -like 'BOOT-INF/lib/*.jar') { $libs[$entry.Name] = $entry.Length }
        }
    } finally { $jar.Dispose() }
    if (!$libs.Count) { throw 'Missing packaged runtime libraries' }
    $repo = Join-Path $HOME '.m2/repository'
    $components = @(Get-ChildItem -LiteralPath $repo -File -Recurse -Filter '*.jar' | Where-Object {
        $libs.ContainsKey($_.Name) -and $libs[$_.Name] -eq $_.Length
    } | ForEach-Object {
        $version = $_.Directory.Name
        $name = $_.Directory.Parent.Name
        $group = [IO.Path]::GetRelativePath($repo,$_.Directory.Parent.Parent.FullName).Replace('\','.').Replace('/','.')
        @{type='library';group=$group;name=$name;version=$version;purl="pkg:maven/$group/$name@$version"}
        $libs.Remove($_.Name)
    })
    # The Boot repackage plugin embeds its own jarmode helper.
    foreach ($lib in @($libs.Keys)) {
        if ($lib -match '^spring-boot-jarmode-tools-(\d+\.\d+\.\d+)\.jar$') {
            $version=$Matches[1]
            $components += @{type='library';group='org.springframework.boot';name='spring-boot-jarmode-tools';version=$version;purl="pkg:maven/org.springframework.boot/spring-boot-jarmode-tools@$version"}
            $libs.Remove($lib)
        }
    }
    if ($libs.Count) { throw "Unmapped runtime libraries: $($libs.Keys -join ', ')" }
    @{bomFormat='CycloneDX';specVersion='1.5';version=1;components=$components} | ConvertTo-Json -Depth 6 | Set-Content "$inputDir/runtime.cdx.json" -Encoding utf8
    $runner = @('--config',"$root/anonymous",'run','--rm','--mount',"type=bind,source=$root/db,target=/root/.cache/trivy")
    $image = 'aquasec/trivy@sha256:bcc376de8d77cfe086a917230e818dc9f8528e3c852f7b1aff648949b6258d1c'
    if ($Refresh) {
        docker @runner $image image --download-db-only --no-progress
        if ($LASTEXITCODE) { throw 'Could not refresh the vulnerability database' }
    }
    foreach ($kind in 'sbom','fs') {
        [string[]]$arguments = if ($kind -eq 'fs') { @('--offline-scan','--scanners','vuln','--include-dev-deps','/scan') } else { '/scan/runtime.cdx.json' }
        docker @runner --network none --pull never --mount "type=bind,source=$inputDir,target=/scan,readonly" $image $kind --skip-db-update --skip-java-db-update --format json @arguments > "$root/$kind.json"
        if ($LASTEXITCODE) { throw "Offline $kind scan failed" }
        $results = (Get-Content -Raw "$root/$kind.json" | ConvertFrom-Json).Results
        if (!$results.Packages) { throw "No $kind packages checked" }
        Write-Output "$kind scanned $($results.Packages.Count) packages"
        $results.Vulnerabilities | Where-Object { $_ } | Group-Object Severity | Select-Object Name,Count
    }
    if ($LabImages) {
        foreach ($service in 'java','web') {
            docker image save -o "$root/$service.tar" "forgecheck-$service"
            if ($LASTEXITCODE) { throw "Cannot export $service lab image" }
            docker @runner --network none --pull never --mount "type=bind,source=$root/$service.tar,target=/image.tar,readonly" $image image --input /image.tar --offline-scan --skip-db-update --skip-java-db-update --no-progress --scanners vuln --pkg-types os --format json > "$root/$service.json"
            if ($LASTEXITCODE) { throw "OS scan failed for $service" }
            $results = (Get-Content -Raw "$root/$service.json" | ConvertFrom-Json).Results
            if (!$results.Packages) { throw "No OS packages detected in $service" }
            Write-Output "$service scanned $($results.Packages.Count) OS packages"
            $results.Vulnerabilities | Where-Object { $_ } | Group-Object Severity | Select-Object Name,Count
        }
    }
} finally { Pop-Location }
