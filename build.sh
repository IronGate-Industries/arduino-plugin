#!/bin/sh
# Builds dist/arduino-plugin.jar. Use "./build.sh test" to run the tests first (Linux/macOS; the fake CLI is a shell script).
set -e
cd "$(dirname "$0")"
rm -rf build
mkdir -p build/classes build/test dist
javac -d build/classes $(find src -name '*.java')
if [ "$1" = "test" ]; then
  javac -cp build/classes -d build/test $(find tests -name '*.java')
  java -cp build/classes:build/test irongate.arduino.UnitTests
  java -cp build/classes:build/test irongate.arduino.FeatureTests
fi
jar --create --file dist/arduino-plugin.jar --main-class irongate.arduino.ArduinoPlugin -C build/classes . ironc-plugin.json data/boards.json bundle/arduino-cli.version bundle/fetch-arduino-cli.sh bundle/fetch-arduino-cli.ps1
echo "Built dist/arduino-plugin.jar"
