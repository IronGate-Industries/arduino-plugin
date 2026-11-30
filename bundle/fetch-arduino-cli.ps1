# Downloads the pinned Arduino CLI into bundle\bin and verifies it against the release checksums.
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
$version = (Get-Content arduino-cli.version -Raw).Trim()
$asset = "arduino-cli_${version}_Windows_64bit.zip"
$base = "https://github.com/arduino/arduino-cli/releases/download/v$version"
$tmp = Join-Path ([IO.Path]::GetTempPath()) ("arduino-cli-" + [guid]::NewGuid())
New-Item -ItemType Directory $tmp | Out-Null
Invoke-WebRequest "$base/$asset" -OutFile "$tmp\$asset"
Invoke-WebRequest "$base/${version}-checksums.txt" -OutFile "$tmp\checksums.txt"
$line = Get-Content "$tmp\checksums.txt" | Where-Object { $_ -match ([regex]::Escape($asset) + '$') } | Select-Object -First 1
if (-not $line) { throw "No checksum listed for $asset. Nothing installed." }
$expected = ($line -split '\s+')[0].ToLower()
$actual = (Get-FileHash "$tmp\$asset" -Algorithm SHA256).Hash.ToLower()
if ($expected -ne $actual) { throw "Checksum mismatch for $asset. Nothing installed." }
Expand-Archive "$tmp\$asset" -DestinationPath "$tmp\x" -Force
New-Item -ItemType Directory -Force bin | Out-Null
Copy-Item "$tmp\x\arduino-cli.exe" "bin\arduino-cli.exe" -Force
Remove-Item -Recurse -Force $tmp
Write-Host "Installed arduino-cli $version to bundle\bin\arduino-cli.exe"
