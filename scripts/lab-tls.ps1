$ErrorActionPreference='Stop'
$path=Join-Path $PSScriptRoot '../.local/tls'
New-Item -Path $path -ItemType Directory -Force | Out-Null
if (Test-Path (Join-Path $path 'key.pem')) { throw "Existing key found. Retain or replace the local test pair explicitly." }
openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj '/CN=localhost' -addext 'subjectAltName=DNS:localhost,IP:127.0.0.1' -keyout (Join-Path $path 'key.pem') -out (Join-Path $path 'cert.pem')
if ($LASTEXITCODE -ne 0) { throw "Local certificate generation failed" }
