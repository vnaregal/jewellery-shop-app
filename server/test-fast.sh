#!/bin/sh
# The full test suite, faster: two test JVMs side by side on one in-memory PostgreSQL.
# Same tests as ./run-mvn.sh test. Extra arguments go to Maven, e.g. ./test-fast.sh -Dtest=StartupTest
cd "$(dirname "$0")" || exit 1
mkdir -p target
# MSYS_NO_PATHCONV: Git Bash must not rewrite the container path.
db=$(MSYS_NO_PATHCONV=1 docker run -d --rm -e POSTGRES_PASSWORD=test --tmpfs /var/lib/postgresql -p 127.0.0.1::5432 postgres:18 \
  -c fsync=off -c synchronous_commit=off -c full_page_writes=off) || exit 1
trap 'docker rm -f "$db" > /dev/null 2>&1' EXIT INT TERM
export TEST_DB_SERVER="127.0.0.1:$(docker port "$db" 5432/tcp | head -1 | sed 's/.*://')"
MAVEN_OPTS="-Xmx384m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Dorg.slf4j.simpleLogger.showDateTime=true -Dorg.slf4j.simpleLogger.dateTimeFormat=HH:mm:ss" ./run-mvn.sh -o test -Dtoolchain.skip=true -DforkCount=2 -DreuseForks=true "$@" > target/test-fast.log 2>&1; rc=$?
grep -E "\[ERROR\]   |\[ERROR\] .*\.java" target/test-fast.log | cut -c1-240 | head -25
[ $rc -ne 0 ] && grep -E "^Caused by" target/test-fast.log | sort -u | cut -c1-300 | head -5
grep -E "Tests run:.*Skipped: [0-9]+$" target/test-fast.log | tail -1
grep -q "Tests run:" target/test-fast.log || { echo "NO TESTS RAN"; grep ERROR target/test-fast.log | head -5 | cut -c1-300; [ $rc -eq 0 ] && rc=1; }
exit $rc
