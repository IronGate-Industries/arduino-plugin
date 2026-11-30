# Builds dist\arduino-plugin.jar with the JDK on PATH. Pass "test" to run the unit tests first.
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
Remove-Item -Recurse -Force build -ErrorAction SilentlyContinue
New-Item -ItemType Directory build\classes, build\test, dist -Force | Out-Null
$sources = Get-ChildItem src -Recurse -Filter *.java | ForEach-Object { $_.FullName }
javac -d build\classes $sources
if ($args[0] -eq "test") {
    $tests = Get-ChildItem tests -Recurse -Filter *.java | ForEach-Object { $_.FullName }
    javac -cp build\classes -d build\test $tests
    java -cp "build\classes;build\test" irongate.arduino.UnitTests
}
jar --create --file dist\arduino-plugin.jar --main-class irongate.arduino.ArduinoPlugin -C build\classes . ironc-plugin.json data/boards.json bundle/arduino-cli.version bundle/fetch-arduino-cli.sh bundle/fetch-arduino-cli.ps1
Write-Host "Built dist\arduino-plugin.jar"
