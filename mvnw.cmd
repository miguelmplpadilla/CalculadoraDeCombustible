@echo off
set "MAVEN_HOME=%TEMP%\apache-maven-3.9.6"
if not exist "%MAVEN_HOME%\bin\mvn.cmd" (
    echo Maven not found. Run: curl -sL "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.6/apache-maven-3.9.6-bin.zip" -o "%TEMP%\maven.zip" ^&^& tar -xf "%TEMP%\maven.zip" -C "%TEMP%"
    exit /b 1
)
"%MAVEN_HOME%\bin\mvn.cmd" %*
