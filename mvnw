#!/bin/sh
set -e
export PATH="/tmp/apache-maven-3.9.6/bin:$PATH"
exec mvn "$@"
