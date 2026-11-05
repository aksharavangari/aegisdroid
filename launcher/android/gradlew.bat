@rem Gradle wrapper launcher for Windows
@echo off
set DIR=%~dp0
if "%DIR%"=="" set DIR=.
java %JAVA_OPTS% %GRADLE_OPTS% -Dorg.gradle.appname=gradlew -classpath "%DIR%gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain %*
