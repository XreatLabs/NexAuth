#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
repo="$PWD/build/api-probe-maven"
./gradlew :API:publishToMavenLocal -Dmaven.repo.local="$repo"
version=$(python3 -c 'from xml.etree import ElementTree as ET
print(ET.parse("API/build/publications/maven/pom-default.xml").findtext("{*}version"))')
./gradlew -p tools/api-probe jar -PapiVersion="$version" -Dmaven.repo.local="$repo"
