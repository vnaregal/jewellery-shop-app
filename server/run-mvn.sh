#!/bin/sh
# Local helper (not committed to CI): Maven on JDK 25 using the Windows certificate store.
export JAVA_HOME="C:\\Users\\rajun\\jdk\\jdk-25.0.5.1+2"
export MAVEN_OPTS="-Djavax.net.ssl.trustStoreType=WINDOWS-ROOT $MAVEN_OPTS"
exec "$(dirname "$0")/mvnw" "$@"
