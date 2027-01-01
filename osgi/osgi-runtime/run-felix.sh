#!/usr/bin/env bash
# Start Apache Felix with all Group 6 bundles (Mac / Linux version of run-felix.ps1).
# Added by Elysia Yung Shi Xi (Module 2). Build first, inside osgi/:  ./mvnw package -DskipTests
set -e
cd "$(dirname "$0")"

MAIN_JAR=$(ls target/felix-dist/lib/org.apache.felix.main-*.jar 2>/dev/null | head -1)
if [ -z "$MAIN_JAR" ]; then
  echo "Felix distribution not built yet. Run './mvnw package -DskipTests' inside osgi/ first."
  exit 1
fi

# Start from a clean bundle cache each time (same as run-felix.ps1)
rm -rf felix-cache

echo "Starting Apache Felix OSGi R8 Container..."
echo "  Launcher : $MAIN_JAR"
echo "  Bundles  : target/felix-dist/bundle"
echo "  Commands : lb | bms:status | bms:shows | m1:help | m2:help | m2:status | m2:seatmap 1 | m3:help | m3:status | m5:help | m5:status | stop <id> | start <id> | stop 0"
echo ""

# bms-data keeps Module 5 accounts and points between runs
exec java \
  -Dfile.encoding=UTF-8 \
  -Dfelix.auto.deploy.dir=target/felix-dist/bundle \
  -Dfelix.auto.deploy.action=install,start \
  -Dorg.osgi.framework.storage=felix-cache \
  "-Dbms.module5.data.dir=${BMS_MODULE5_DATA_DIR:-bms-data}" \
  -Dorg.osgi.framework.storage.clean=onFirstInit \
  -jar "$MAIN_JAR"
