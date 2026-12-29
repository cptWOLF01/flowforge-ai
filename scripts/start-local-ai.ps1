# Start the isolated local model and Flow Forge demo. No API token is required.
[CmdletBinding()]
param([switch]$Offline)
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $model = '.local/qwen4b.gguf'
    $expected = '3605803b982cb64aead44f6c1b2ae36e3acdb41d8e46c8a94c6533bc4c67e597'
    if (!(Test-Path -LiteralPath $model)) {
        if ($Offline) { throw 'Missing .local/qwen4b.gguf. Run without -Offline once.' }
        New-Item -ItemType Directory -Path .local -Force | Out-Null
        $partial = '.local/qwen4b.gguf.partial'
        $source = 'https://huggingface.co/unsloth/Qwen3-4B-Instruct-2507-GGUF/resolve/a06e946bb6b655725eafa393f4a9745d460374c9/Qwen3-4B-Instruct-2507-Q4_K_M.gguf?download=true'
        curl.exe -q --fail --show-error --location --proto '=https' --retry 3 -C - $source -o $partial
        if ($LASTEXITCODE) { throw 'Download incomplete. Rerun to resume it.' }
        if ((Get-FileHash -LiteralPath $partial).Hash -ne $expected) { throw 'Model checksum mismatch.' }
        Move-Item -LiteralPath $partial -Destination $model
    } elseif ((Get-FileHash -LiteralPath $model).Hash -ne $expected) { throw 'Model checksum mismatch.' }
    $compose = @('compose','-p','forgecheck','-f','docker-compose.yml','-f','infrastructure/isolated.yml','-f','infrastructure/local-ai.yml')
    $options = if ($Offline) { @('--no-build','--pull','never') } else { @('--build') }
    docker @compose up -d --wait --wait-timeout 210 @options
    if ($LASTEXITCODE) { throw 'Check local Docker services and model memory.' }
    docker @compose exec -T web nginx -s reload
    if ($LASTEXITCODE) { throw 'Nginx reload failed' }
    Write-Output 'Open http://127.0.0.1:18098 and choose Generate.'
} finally {
    Pop-Location
}
