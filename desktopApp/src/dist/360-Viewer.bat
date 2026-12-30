@echo off
setlocal EnableExtensions DisableDelayedExpansion

if not exist "%~dp0360-Viewer.jar" goto missing
if not exist "%~dp0lib\" goto missing
set "JAVA_CMD=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA_CMD=%JAVA_HOME%\bin\java.exe"
"%JAVA_CMD%" -jar "%~dp0360-Viewer.jar" %*
if not errorlevel 1 exit /b 0
echo 360 Viewer could not start. Check that Java 21 is installed and available via JAVA_HOME or PATH. 1>&2
goto failed

:missing
echo Extract the full 360 Viewer ZIP, including the lib folder. 1>&2
:failed
if not defined CI pause
exit /b 1
